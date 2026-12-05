package com.crosswalkdata.di.trans.steps.parquet.util;

import org.duckdb.DuckDBAppender;
import org.duckdb.DuckDBConnection;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.exception.KettleValueException;
import org.pentaho.di.core.row.ValueMetaInterface;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Collects PDI rows in an embedded DuckDB table and writes them to a Parquet file with {@code COPY ... TO}.
 *
 * <p>DuckDB keeps the table in memory and spills to a private temporary folder when it does not fit, so large outputs
 * do not need a large heap. Insertion order is preserved in the written file.</p>
 */
public final class ParquetRowWriter implements AutoCloseable {

  /** Compression codecs accepted by DuckDB's Parquet writer. */
  public static final String[] COMPRESSIONS = { "SNAPPY", "ZSTD", "GZIP", "LZ4_RAW", "BROTLI", "UNCOMPRESSED" };

  private static final String TABLE = "pdi_rows";

  /** An output column: its Parquet name and DuckDB type, and the stream field it is written from. */
  public static final class Column {
    final String name;
    final String type;
    final int precision;
    final int scale;
    final ValueMetaInterface source;
    final int sourceIndex;

    /**
     * @param type      one of {@link ParquetTypes#OUTPUT_TYPES}
     * @param precision decimal precision (DECIMAL only)
     * @param scale     decimal scale (DECIMAL only)
     */
    public Column( String name, String type, int precision, int scale, ValueMetaInterface source,
                   int sourceIndex ) {
      this.name = name;
      this.type = type;
      this.precision = precision;
      this.scale = scale;
      this.source = source;
      this.sourceIndex = sourceIndex;
    }

    public String getName() {
      return name;
    }

    /** The DuckDB column type, with precision and scale for decimals. */
    public String typeDdl() {
      return "DECIMAL".equals( type ) ? "DECIMAL(" + precision + "," + scale + ")" : type;
    }

    String ddl() {
      return "DECIMAL".equals( type )
        ? DuckDB.identifier( name ) + " DECIMAL(" + precision + ", " + scale + ")"
        : DuckDB.identifier( name ) + " " + type;
    }
  }

  private final Path tempDirectory;
  private final Connection connection;
  private final boolean ownsConnection;
  private final String table;
  private final DuckDBAppender appender;
  private final Column[] columns;
  private final ZoneId zone = ZoneId.systemDefault();
  private long rowCount;
  private boolean appenderClosed;

  private ParquetRowWriter( Path tempDirectory, Connection connection, boolean ownsConnection, String table,
                            DuckDBAppender appender, Column[] columns ) {
    this.tempDirectory = tempDirectory;
    this.connection = connection;
    this.ownsConnection = ownsConnection;
    this.table = table;
    this.appender = appender;
    this.columns = columns;
  }

  /**
   * Creates {@code table} in a connection the caller owns and appends rows to it, for example to make incoming rows
   * queryable with SQL. Call {@link #endLoad()} before querying the table; {@link #close()} leaves the connection
   * open.
   */
  public static ParquetRowWriter loadInto( Connection connection, String table, List<Column> columns )
    throws KettleException {
    validate( columns );
    try {
      return new ParquetRowWriter( null, connection, false, table, createTable( connection, table, columns ),
        columns.toArray( new Column[ 0 ] ) );
    } catch ( SQLException e ) {
      throw new KettleException( "Unable to create table " + table + ": " + e.getMessage(), e );
    }
  }

  /** Finishes appending; the rows are then visible to queries on the same connection. */
  public void endLoad() throws KettleException {
    try {
      closeAppender();
    } catch ( SQLException e ) {
      throw new KettleException( "Unable to finish loading table " + table + ": " + e.getMessage(), e );
    }
  }

  private static DuckDBAppender createTable( Connection connection, String table, List<Column> columns )
    throws SQLException {
    List<String> ddl = new ArrayList<>();
    for ( Column column : columns ) {
      ddl.add( column.ddl() );
    }
    try ( Statement statement = connection.createStatement() ) {
      statement.execute( "CREATE TABLE " + DuckDB.identifier( table ) + " (" + String.join( ", ", ddl ) + ")" );
    }
    return connection.unwrap( DuckDBConnection.class ).createAppender( "main", table );
  }

  /** Creates the staging table for the given columns. */
  public static ParquetRowWriter open( List<Column> columns, String memoryLimit ) throws KettleException {
    validate( columns );
    Path temp = null;
    Connection connection = null;
    try {
      temp = Files.createTempDirectory( "parquet-plugin-out-" );
      connection = DuckDB.open( temp, memoryLimit );
      DuckDBAppender appender = createTable( connection, TABLE, columns );
      return new ParquetRowWriter( temp, connection, true, TABLE, appender, columns.toArray( new Column[ 0 ] ) );
    } catch ( IOException | SQLException e ) {
      closeQuietly( connection );
      deleteTree( temp );
      throw new KettleException( "Unable to prepare the Parquet output: " + e.getMessage(), e );
    }
  }

  /** Appends one PDI row. */
  public void write( Object[] row ) throws KettleException {
    Column current = null;
    try {
      appender.beginRow();
      for ( Column column : columns ) {
        current = column;
        append( column, row[ column.sourceIndex ] );
      }
      appender.endRow();
      rowCount++;
    } catch ( SQLException e ) {
      throw new KettleException( "Unable to write column '" + ( current == null ? "?" : current.name )
        + "' to the Parquet output: " + e.getMessage(), e );
    }
  }

  public long getRowCount() {
    return rowCount;
  }

  /**
   * Writes everything appended so far to a Parquet file.
   *
   * @param target       the local file to create; it must not exist
   * @param compression  one of {@link #COMPRESSIONS}
   * @param rowGroupSize rows per row group; 0 or less keeps DuckDB's default
   */
  public void finish( Path target, String compression, long rowGroupSize ) throws KettleException {
    try {
      closeAppender();
      StringBuilder sql = new StringBuilder( "COPY " ).append( DuckDB.identifier( table ) ).append( " TO " )
        .append( DuckDB.literal( target.toString() ) ).append( " (FORMAT PARQUET, COMPRESSION " )
        .append( DuckDB.literal( compression( compression ) ) );
      if ( rowGroupSize > 0 ) {
        sql.append( ", ROW_GROUP_SIZE " ).append( rowGroupSize );
      }
      sql.append( ')' );
      try ( Statement statement = connection.createStatement() ) {
        statement.execute( sql.toString() );
      }
    } catch ( SQLException e ) {
      throw new KettleException( "Unable to write the Parquet file " + target + ": " + e.getMessage(), e );
    }
  }

  @Override
  public void close() {
    try {
      closeAppender();
    } catch ( SQLException ignored ) {
      // the connection close below releases it
    }
    if ( ownsConnection ) {
      closeQuietly( connection );
      deleteTree( tempDirectory );
    }
  }

  private void closeAppender() throws SQLException {
    if ( !appenderClosed ) {
      appenderClosed = true;
      appender.close();
    }
  }

  private void append( Column column, Object value ) throws SQLException, KettleException {
    ValueMetaInterface source = column.source;
    if ( value == null || source.isNull( value ) ) {
      appender.appendNull();
      return;
    }
    switch ( column.type ) {
      case "BOOLEAN":
        appender.append( source.getBoolean( value ).booleanValue() );
        break;
      case "TINYINT":
        appender.append( (byte) inRange( column, source.getInteger( value ), Byte.MIN_VALUE, Byte.MAX_VALUE ) );
        break;
      case "SMALLINT":
        appender.append( (short) inRange( column, source.getInteger( value ), Short.MIN_VALUE, Short.MAX_VALUE ) );
        break;
      case "INTEGER":
        appender.append( (int) inRange( column, source.getInteger( value ), Integer.MIN_VALUE, Integer.MAX_VALUE ) );
        break;
      case "BIGINT":
        appender.append( source.getInteger( value ).longValue() );
        break;
      case "FLOAT":
        appender.append( source.getNumber( value ).floatValue() );
        break;
      case "DOUBLE":
        appender.append( source.getNumber( value ).doubleValue() );
        break;
      case "DECIMAL":
        appender.append( decimal( column, source.getBigNumber( value ) ) );
        break;
      case "DATE":
        appender.append( instant( source, value ).atZone( zone ).toLocalDate() );
        break;
      case "TIMESTAMP":
        appender.append( instant( source, value ).atZone( zone ).toLocalDateTime() );
        break;
      case "TIMESTAMP WITH TIME ZONE":
        appender.append( OffsetDateTime.ofInstant( instant( source, value ), ZoneOffset.UTC ) );
        break;
      case "BLOB":
        appender.append( source.getBinary( value ) );
        break;
      default:
        appender.append( source.getString( value ) );
        break;
    }
  }

  private static Instant instant( ValueMetaInterface source, Object value ) throws KettleValueException {
    java.util.Date date = source.getDate( value );
    return date instanceof java.sql.Timestamp ? ( (java.sql.Timestamp) date ).toInstant() : date.toInstant();
  }

  private static long inRange( Column column, Long value, long min, long max ) throws KettleException {
    if ( value < min || value > max ) {
      throw new KettleException( "Value " + value + " of field '" + column.source.getName() + "' does not fit in "
        + column.type + " column '" + column.name + "'" );
    }
    return value;
  }

  private static BigDecimal decimal( Column column, BigDecimal value ) throws KettleException {
    BigDecimal scaled = value.setScale( column.scale, RoundingMode.HALF_UP );
    if ( scaled.precision() - scaled.scale() > column.precision - column.scale ) {
      throw new KettleException( "Value " + value.toPlainString() + " of field '" + column.source.getName()
        + "' does not fit in DECIMAL(" + column.precision + ", " + column.scale + ") column '" + column.name + "'" );
    }
    return scaled;
  }

  static String compression( String configured ) {
    String value = configured == null || configured.trim().isEmpty()
      ? "SNAPPY" : configured.trim().toUpperCase( Locale.ROOT );
    if ( "NONE".equals( value ) ) {
      value = "UNCOMPRESSED";
    }
    for ( String supported : COMPRESSIONS ) {
      if ( supported.equals( value ) ) {
        return supported.toLowerCase( Locale.ROOT );
      }
    }
    throw new IllegalArgumentException( "Unsupported Parquet compression: " + configured );
  }

  private static void validate( List<Column> columns ) throws KettleException {
    if ( columns.isEmpty() ) {
      throw new KettleException( "The Parquet output has no fields to write" );
    }
    Set<String> names = new HashSet<>();
    for ( Column column : columns ) {
      if ( column.name == null || column.name.trim().isEmpty() ) {
        throw new KettleException( "Every Parquet output column needs a name" );
      }
      // DuckDB column names are case-insensitive, so "Id" and "id" would collide.
      if ( !names.add( column.name.toLowerCase( Locale.ROOT ) ) ) {
        throw new KettleException( "The Parquet column name '" + column.name + "' is used more than once" );
      }
      if ( "DECIMAL".equals( column.type ) && ( column.precision < 1
        || column.precision > ParquetTypes.MAX_DECIMAL_PRECISION || column.scale < 0
        || column.scale > column.precision ) ) {
        throw new KettleException( "Column '" + column.name + "' has an invalid DECIMAL(" + column.precision + ", "
          + column.scale + "); precision must be 1-38 and scale between 0 and the precision" );
      }
    }
  }

  private static void closeQuietly( Connection connection ) {
    if ( connection != null ) {
      try {
        connection.close();
      } catch ( SQLException ignored ) {
        // nothing more can be done
      }
    }
  }

  private static void deleteTree( Path root ) {
    if ( root == null ) {
      return;
    }
    try ( Stream<Path> walk = Files.walk( root ) ) {
      walk.sorted( Comparator.reverseOrder() ).forEach( p -> p.toFile().delete() );
    } catch ( IOException ignored ) {
      // best effort: the folder lives under java.io.tmpdir
    }
  }
}
