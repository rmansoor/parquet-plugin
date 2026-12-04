package com.crosswalkdata.di.trans.steps.parquet.util;

import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaString;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Streams rows from Parquet files through DuckDB and converts each column to the PDI type configured for it.
 *
 * <p>Each field is read the most direct way its source column allows: decimals become BigNumbers without a detour
 * through double, UTC-adjusted timestamps become exact instants, and anything that needs interpretation (for example a
 * text column read as a Date with a format mask) is read as text and converted with PDI's own conversion rules.</p>
 */
public final class ParquetRowReader implements AutoCloseable {

  /** A field to read: the Parquet column and the PDI value it becomes. */
  public static final class Field {
    final String column;
    final ValueMetaInterface target;

    public Field( String column, ValueMetaInterface target ) {
      this.column = column;
      this.target = target;
    }
  }

  /**
   * How a column is read. Date/time values are always fetched as epoch microseconds and converted here: DuckDB
   * 2.0.1's JDBC driver converts TIMESTAMP WITH TIME ZONE with a wrong offset just after a daylight-saving change in
   * the JVM time zone, so its own date/time conversion is not used.
   */
  private enum Read { STRING, LONG, DOUBLE, DECIMAL, DECIMAL_FROM_TEXT, BOOLEAN, UTC_MICROS, WALL_CLOCK_MICROS, BYTES,
    BYTES_FROM_TEXT, CONVERT_TEXT }

  static final String FILENAME_COLUMN = "__pdi_source_file";

  private final Statement statement;
  private final ResultSet rows;
  private final Field[] fields;
  private final Read[] reads;
  private final ValueMetaString[] textSources;
  private final ParquetSources sources;
  private final boolean includeFilename;
  private final ZoneId zone = ZoneId.systemDefault();

  private ParquetRowReader( Statement statement, ResultSet rows, Field[] fields, Read[] reads,
                            ValueMetaString[] textSources, ParquetSources sources, boolean includeFilename ) {
    this.statement = statement;
    this.rows = rows;
    this.fields = fields;
    this.reads = reads;
    this.textSources = textSources;
    this.sources = sources;
    this.includeFilename = includeFilename;
  }

  /**
   * Starts reading.
   *
   * @param includeFilename append the source file name as an extra String value at the end of each row
   * @param limit           maximum rows to read; 0 or less reads everything
   */
  public static ParquetRowReader open( Connection duckDb, ParquetSources sources, List<Field> fields,
                                       boolean unionByName, boolean hivePartitioning, boolean includeFilename,
                                       long limit ) throws KettleException {
    List<ParquetColumn> schema;
    try {
      schema = ParquetColumn.describe( duckDb, sources.paths(), unionByName, hivePartitioning );
    } catch ( SQLException e ) {
      throw new KettleException( "Unable to read the Parquet files: " + e.getMessage(), e );
    }
    String relation = ParquetColumn.readParquet( sources.paths(), unionByName, hivePartitioning,
      includeFilename ? FILENAME_COLUMN : null );
    return openRelation( duckDb, relation, schema, fields, includeFilename, sources, limit,
      "Unable to read the Parquet files" );
  }

  /**
   * Runs a SQL query and reads its result as PDI rows, converting each column the same way as Parquet columns.
   *
   * @param sql a single SELECT (or WITH ... SELECT) statement
   */
  public static ParquetRowReader openQuery( Connection duckDb, String sql, List<Field> fields ) throws KettleException {
    String query = ParquetColumn.stripTerminator( sql );
    List<ParquetColumn> schema;
    try {
      schema = ParquetColumn.describeQuery( duckDb, query );
    } catch ( SQLException e ) {
      throw new KettleException( "The SQL query is not valid: " + e.getMessage(), e );
    }
    return openRelation( duckDb, "(" + query + ") AS pdi_query", schema, fields, false, null, 0,
      "Unable to run the SQL query" );
  }

  /** Reads a table relation (for example {@code delta_scan(...)}) with the same conversions as Parquet files. */
  public static ParquetRowReader openTable( Connection duckDb, String relation, List<Field> fields, long limit )
    throws KettleException {
    List<ParquetColumn> schema;
    try {
      schema = ParquetColumn.describeQuery( duckDb, "SELECT * FROM " + relation );
    } catch ( SQLException e ) {
      throw new KettleException( e.getMessage(), e );
    }
    return openRelation( duckDb, relation, schema, fields, false, null, limit, "Unable to read the table" );
  }

  private static ParquetRowReader openRelation( Connection duckDb, String relation, List<ParquetColumn> schema,
                                                List<Field> fields, boolean includeFilename, ParquetSources sources,
                                                long limit, String failure ) throws KettleException {
    try {
      Field[] fieldArray = fields.toArray( new Field[ 0 ] );
      Read[] reads = new Read[ fieldArray.length ];
      ValueMetaString[] textSources = new ValueMetaString[ fieldArray.length ];
      List<String> select = new ArrayList<>();
      for ( int i = 0; i < fieldArray.length; i++ ) {
        Field field = fieldArray[ i ];
        ParquetColumn column = find( schema, field.column );
        String source = DuckDB.identifier( column.getName() );
        ParquetTypes.Kind kind = ParquetTypes.kindOf( column.getType() );
        reads[ i ] = plan( kind, field.target.getType() );
        select.add( expression( reads[ i ], kind, source ) + " AS " + DuckDB.identifier( "c" + i ) );
        if ( reads[ i ] == Read.CONVERT_TEXT ) {
          ValueMetaString text = new ValueMetaString( field.target.getName() );
          text.setConversionMask( field.target.getConversionMask() );
          text.setDecimalSymbol( field.target.getDecimalSymbol() );
          text.setGroupingSymbol( field.target.getGroupingSymbol() );
          text.setCurrencySymbol( field.target.getCurrencySymbol() );
          textSources[ i ] = text;
        }
      }
      if ( includeFilename ) {
        select.add( DuckDB.identifier( FILENAME_COLUMN ) );
      }
      if ( select.isEmpty() ) {
        throw new KettleException( "No output fields are configured" );
      }
      String sql = "SELECT " + String.join( ", ", select ) + " FROM " + relation
        + ( limit > 0 ? " LIMIT " + limit : "" );
      Statement statement = duckDb.createStatement();
      try {
        ResultSet rows = statement.executeQuery( sql );
        return new ParquetRowReader( statement, rows, fieldArray, reads, textSources, sources, includeFilename );
      } catch ( SQLException e ) {
        statement.close();
        throw e;
      }
    } catch ( SQLException e ) {
      throw new KettleException( failure + ": " + e.getMessage(), e );
    }
  }

  /** The next row converted to PDI values (one per field, plus the file name if requested), or {@code null}. */
  public Object[] next() throws KettleException {
    try {
      if ( !rows.next() ) {
        return null;
      }
      int width = fields.length + ( includeFilename ? 1 : 0 );
      Object[] row = new Object[ width ];
      for ( int i = 0; i < fields.length; i++ ) {
        row[ i ] = value( i, i + 1 );
      }
      if ( includeFilename ) {
        String name = rows.getString( fields.length + 1 );
        row[ fields.length ] = sources == null ? name : sources.originalName( name );
      }
      return row;
    } catch ( SQLException e ) {
      throw new KettleException( "Unable to read a Parquet row: " + e.getMessage(), e );
    }
  }

  private Object value( int i, int column ) throws SQLException, KettleException {
    switch ( reads[ i ] ) {
      case STRING: {
        return rows.getString( column );
      }
      case LONG: {
        long v = rows.getLong( column );
        return rows.wasNull() ? null : v;
      }
      case DOUBLE: {
        double v = rows.getDouble( column );
        return rows.wasNull() ? null : v;
      }
      case DECIMAL:
        return rows.getBigDecimal( column );
      case DECIMAL_FROM_TEXT: {
        String v = rows.getString( column );
        return v == null ? null : new BigDecimal( v );
      }
      case BOOLEAN: {
        boolean v = rows.getBoolean( column );
        return rows.wasNull() ? null : v;
      }
      case UTC_MICROS: {
        long micros = rows.getLong( column );
        return rows.wasNull() ? null : temporal( i, epochMicros( micros ) );
      }
      case WALL_CLOCK_MICROS: {
        // TIMESTAMP without time zone (and DATE) is a wall-clock value; PDI interprets it in the JVM time zone, as it
        // does for database timestamps. epoch_us() of a wall-clock value encodes that wall-clock time as if in UTC.
        long micros = rows.getLong( column );
        if ( rows.wasNull() ) {
          return null;
        }
        Instant asUtc = epochMicros( micros );
        LocalDateTime wallClock = LocalDateTime.ofEpochSecond( asUtc.getEpochSecond(), asUtc.getNano(), ZoneOffset.UTC );
        return temporal( i, wallClock.atZone( zone ).toInstant() );
      }
      case BYTES:
        return rows.getBytes( column );
      case BYTES_FROM_TEXT: {
        String v = rows.getString( column );
        return v == null ? null : v.getBytes( StandardCharsets.UTF_8 );
      }
      case CONVERT_TEXT:
      default: {
        String v = rows.getString( column );
        return v == null ? null : fields[ i ].target.convertData( textSources[ i ], v );
      }
    }
  }

  private Object temporal( int field, Instant instant ) {
    return fields[ field ].target.getType() == ValueMetaInterface.TYPE_TIMESTAMP
      ? java.sql.Timestamp.from( instant ) : new java.util.Date( instant.toEpochMilli() );
  }

  private static Instant epochMicros( long micros ) {
    return Instant.ofEpochSecond( Math.floorDiv( micros, 1_000_000L ), Math.floorMod( micros, 1_000_000L ) * 1_000L );
  }

  /** Chooses how a column of the given kind becomes a value of the given PDI type. */
  static Read plan( ParquetTypes.Kind kind, int kettleType ) {
    boolean numeric = kind == ParquetTypes.Kind.INTEGER || kind == ParquetTypes.Kind.UNSIGNED_OR_HUGE_INTEGER
      || kind == ParquetTypes.Kind.FLOATING || kind == ParquetTypes.Kind.DECIMAL;
    switch ( kettleType ) {
      case ValueMetaInterface.TYPE_STRING:
        return Read.STRING;
      case ValueMetaInterface.TYPE_INTEGER:
        return numeric || kind == ParquetTypes.Kind.BOOLEAN ? Read.LONG : Read.CONVERT_TEXT;
      case ValueMetaInterface.TYPE_NUMBER:
        return numeric ? Read.DOUBLE : Read.CONVERT_TEXT;
      case ValueMetaInterface.TYPE_BIGNUMBER:
        if ( kind == ParquetTypes.Kind.DECIMAL ) {
          return Read.DECIMAL;
        }
        return numeric ? Read.DECIMAL_FROM_TEXT : Read.CONVERT_TEXT;
      case ValueMetaInterface.TYPE_BOOLEAN:
        return kind == ParquetTypes.Kind.BOOLEAN || numeric ? Read.BOOLEAN : Read.CONVERT_TEXT;
      case ValueMetaInterface.TYPE_DATE:
      case ValueMetaInterface.TYPE_TIMESTAMP:
        if ( kind == ParquetTypes.Kind.TIMESTAMP_TZ ) {
          return Read.UTC_MICROS;
        }
        return kind == ParquetTypes.Kind.DATE || kind == ParquetTypes.Kind.TIMESTAMP
          ? Read.WALL_CLOCK_MICROS : Read.CONVERT_TEXT;
      case ValueMetaInterface.TYPE_BINARY:
        return kind == ParquetTypes.Kind.BINARY ? Read.BYTES : Read.BYTES_FROM_TEXT;
      default:
        return Read.CONVERT_TEXT;
    }
  }

  /** The SELECT expression that hands the column to the chosen reader in the shape it expects. */
  private static String expression( Read read, ParquetTypes.Kind kind, String column ) {
    switch ( read ) {
      case LONG:
        return "CAST(" + column + " AS BIGINT)";
      case DOUBLE:
        return "CAST(" + column + " AS DOUBLE)";
      case BOOLEAN:
        return kind == ParquetTypes.Kind.BOOLEAN ? column : "CAST(" + column + " AS BOOLEAN)";
      case UTC_MICROS:
        return "epoch_us(" + column + ")";
      case WALL_CLOCK_MICROS:
        return kind == ParquetTypes.Kind.DATE ? "epoch_us(CAST(" + column + " AS TIMESTAMP))" : "epoch_us(" + column + ")";
      case DECIMAL:
      case BYTES:
        return column;
      case STRING:
        return kind == ParquetTypes.Kind.STRING ? column : "CAST(" + column + " AS VARCHAR)";
      default:
        return "CAST(" + column + " AS VARCHAR)";
    }
  }

  private static ParquetColumn find( List<ParquetColumn> schema, String name ) throws KettleException {
    for ( ParquetColumn column : schema ) {
      if ( column.getName().equals( name ) ) {
        return column;
      }
    }
    for ( ParquetColumn column : schema ) {
      if ( column.getName().equalsIgnoreCase( name ) ) {
        return column;
      }
    }
    throw new KettleException( "Column '" + name + "' is not in the Parquet files. Available columns: "
      + schema.stream().map( ParquetColumn::getName ).collect( Collectors.joining( ", " ) ) );
  }

  @Override
  public void close() {
    try {
      rows.close();
    } catch ( SQLException ignored ) {
      // closing the statement below releases everything
    }
    try {
      statement.close();
    } catch ( SQLException ignored ) {
      // the connection is closed by the owner
    }
  }
}
