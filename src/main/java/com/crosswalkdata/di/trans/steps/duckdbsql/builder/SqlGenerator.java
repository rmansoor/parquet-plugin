package com.crosswalkdata.di.trans.steps.duckdbsql.builder;

import com.crosswalkdata.di.trans.steps.parquet.util.DuckDB;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetTypes;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Turns a {@link QueryModel} into a DuckDB SELECT. Identifiers are quoted, filter values are typed from their column
 * (numbers unquoted and validated, dates and timestamps as typed literals, booleans as true/false, everything else as
 * an escaped string), and when any output is aggregated the other outputs become the GROUP BY.
 */
public final class SqlGenerator {

  /** A problem in the model that makes the SQL invalid; the message is meant for the user. */
  public static final class ModelException extends Exception {
    public ModelException( String message ) {
      super( message );
    }
  }

  private SqlGenerator() {
  }

  public static String generate( QueryModel m ) throws ModelException {
    if ( m.sources.isEmpty() ) {
      throw new ModelException( "Add at least one source" );
    }
    StringBuilder sql = new StringBuilder( "SELECT " );
    if ( m.distinct ) {
      sql.append( "DISTINCT " );
    }
    List<String> groupBy = new ArrayList<>();
    boolean aggregated = m.outputs.stream().anyMatch( SqlGenerator::isAggregate );
    if ( m.outputs.isEmpty() ) {
      sql.append( "*" );
    } else {
      List<String> items = new ArrayList<>();
      for ( QueryModel.Output o : m.outputs ) {
        String expr = outputExpression( m, o );
        if ( aggregated && !isAggregate( o ) ) {
          groupBy.add( expr );
        }
        String name = blank( o.name ) ? defaultName( o ) : o.name.trim();
        items.add( name == null ? expr : expr + " AS " + DuckDB.identifier( name ) );
      }
      sql.append( String.join( ",\n       ", items ) );
    }
    QueryModel.Source base = m.sources.get( 0 );
    sql.append( "\nFROM " ).append( relation( base ) ).append( ' ' ).append( DuckDB.identifier( base.alias ) );
    for ( QueryModel.Join j : m.joins ) {
      QueryModel.Source right = m.source( j.right );
      if ( right == null ) {
        throw new ModelException( "Join: unknown source '" + j.right + "'" );
      }
      if ( j.keys.isEmpty() ) {
        throw new ModelException( "Join to " + j.right + ": pick at least one pair of key columns" );
      }
      List<String> on = new ArrayList<>();
      for ( String[] k : j.keys ) {
        on.add( qualified( m, k[ 0 ] ) + " = " + qualified( m, k[ 1 ] ) );
      }
      sql.append( "\n" ).append( j.type.sql ).append( ' ' ).append( relation( right ) ).append( ' ' )
        .append( DuckDB.identifier( right.alias ) ).append( " ON " ).append( String.join( " AND ", on ) );
    }
    for ( QueryModel.Source s : m.sources ) {
      if ( s != base && m.joins.stream().noneMatch( j -> j.right.equalsIgnoreCase( s.alias ) ) ) {
        throw new ModelException( "Source '" + s.alias + "' is not joined; add a join or remove it" );
      }
    }
    if ( !m.filters.isEmpty() ) {
      sql.append( "\nWHERE " ).append( where( m ) );
    }
    if ( !groupBy.isEmpty() ) {
      sql.append( "\nGROUP BY " ).append( String.join( ", ", groupBy ) );
    }
    if ( !m.sorts.isEmpty() ) {
      List<String> order = new ArrayList<>();
      for ( QueryModel.Sort s : m.sorts ) {
        order.add( sortExpression( m, s.column ) + ( s.descending ? " DESC" : "" ) );
      }
      sql.append( "\nORDER BY " ).append( String.join( ", ", order ) );
    }
    if ( m.limit > 0 ) {
      sql.append( "\nLIMIT " ).append( m.limit );
    }
    return sql.toString();
  }

  /** The FROM/JOIN relation for a source, keeping variables in the location (the step resolves them). */
  static String relation( QueryModel.Source s ) throws ModelException {
    return relation( s, false );
  }

  /**
   * @param resolve use the resolved location (to read columns or test now) instead of the location as entered
   */
  static String relation( QueryModel.Source s, boolean resolve ) throws ModelException {
    if ( blank( s.location ) ) {
      throw new ModelException( "Source '" + s.alias + "' has no location" );
    }
    String loc = ( resolve ? s.readable() : s.location ).trim();
    String probe = s.readable().trim(); // folder detection needs a real path
    switch ( s.type ) {
      case STREAM:
        return DuckDB.identifier( loc );
      case PARQUET:
        return "read_parquet(" + DuckDB.literal( isFolder( probe ) ? stripSlash( loc ) + "/**/*.parquet" : loc )
          + ", union_by_name = true)";
      case CSV:
        return "read_csv_auto(" + DuckDB.literal( isFolder( probe ) ? stripSlash( loc ) + "/*.csv" : loc ) + ")";
      case JSON:
        return "read_json_auto(" + DuckDB.literal( isFolder( probe ) ? stripSlash( loc ) + "/*.json" : loc ) + ")";
      case DELTA:
        return "delta_scan(" + DuckDB.literal( loc ) + ")";
      case ICEBERG:
        try {
          // a table folder (latest metadata, even without a version hint) or a metadata.json file
          // the Iceberg metadata version is resolved now, so the table location is written resolved too
          return com.crosswalkdata.di.trans.steps.parquet.util.LakeTables.iceberg( Paths.get( probe ), null );
        } catch ( org.pentaho.di.core.exception.KettleException e ) {
          throw new ModelException( "Source '" + s.alias + "': " + e.getSuperMessage().trim() );
        }
      default:
        throw new ModelException( "Unsupported source type " + s.type );
    }
  }

  private static String outputExpression( QueryModel m, QueryModel.Output o ) throws ModelException {
    String base;
    if ( !blank( o.expression ) ) {
      base = o.expression.trim();
    } else if ( blank( o.column ) || "*".equals( o.column.trim() ) ) {
      if ( o.aggregate == QueryModel.Aggregate.COUNT ) {
        return "count(*)";
      }
      if ( o.aggregate != QueryModel.Aggregate.NONE ) {
        throw new ModelException( o.aggregate + " needs a column" );
      }
      return "*";
    } else {
      base = qualified( m, o.column );
    }
    switch ( o.aggregate ) {
      case NONE:
        return base;
      case COUNT_DISTINCT:
        return "count(DISTINCT " + base + ")";
      default:
        return o.aggregate.function + "(" + base + ")";
    }
  }

  /** Aggregate functions that make a calculated expression an aggregate (it must not be grouped by). */
  private static final java.util.regex.Pattern AGGREGATE_CALL = java.util.regex.Pattern.compile(
    "(?i)\\b(sum|avg|mean|min|max|count|median|mode|stddev\\w*|var_\\w+|variance|string_agg|group_concat|list|"
      + "array_agg|any_value|first|last|arg_max|arg_min|max_by|min_by|quantile\\w*|approx_\\w+|bool_and|bool_or|"
      + "bit_and|bit_or|product|histogram|entropy|kurtosis|skewness|corr|covar_\\w+|regr_\\w+)\\s*\\(" );

  /** True when the output is aggregated: an aggregate picked, or an expression that calls an aggregate function. */
  static boolean isAggregate( QueryModel.Output o ) {
    return o.aggregate != QueryModel.Aggregate.NONE
      || ( !blank( o.expression ) && AGGREGATE_CALL.matcher( o.expression ).find() );
  }

  /** Output name when none is given: the column name, or aggregate_column for aggregates. */
  private static String defaultName( QueryModel.Output o ) {
    String col = blank( o.column ) || "*".equals( o.column.trim() ) ? null
      : o.column.substring( o.column.indexOf( '.' ) + 1 );
    if ( o.aggregate == QueryModel.Aggregate.NONE ) {
      return blank( o.expression ) ? col : null;
    }
    String fn = o.aggregate.name().toLowerCase( Locale.ROOT );
    return col == null ? fn : fn + "_" + col;
  }

  /** "alias.column" → "alias"."column", checked against the model's columns when they are known. */
  static String qualified( QueryModel m, String qualifiedColumn ) throws ModelException {
    if ( blank( qualifiedColumn ) || !qualifiedColumn.contains( "." ) ) {
      throw new ModelException( "Pick a column as source.column, not '" + qualifiedColumn + "'" );
    }
    int dot = qualifiedColumn.indexOf( '.' );
    String alias = qualifiedColumn.substring( 0, dot ).trim();
    String column = qualifiedColumn.substring( dot + 1 ).trim();
    QueryModel.Source s = m.source( alias );
    if ( s == null ) {
      throw new ModelException( "Unknown source '" + alias + "' in " + qualifiedColumn );
    }
    if ( !s.columns.isEmpty() && s.column( column ) == null ) {
      throw new ModelException( "Source '" + alias + "' has no column '" + column + "'" );
    }
    QueryModel.Column c = s.column( column );
    return DuckDB.identifier( s.alias ) + "." + DuckDB.identifier( c == null ? column : c.name );
  }

  private static String sortExpression( QueryModel m, String column ) throws ModelException {
    for ( QueryModel.Output o : m.outputs ) {
      String name = blank( o.name ) ? defaultName( o ) : o.name.trim();
      if ( name != null && name.equalsIgnoreCase( column.trim() ) ) {
        return DuckDB.identifier( name );
      }
    }
    return qualified( m, column );
  }

  /**
   * The WHERE condition: filters joined by AND, with OR starting a new group. Groups are parenthesised when there is
   * more than one, so the SQL reads the same way the builder's rows do.
   */
  static String where( QueryModel m ) throws ModelException {
    List<List<String>> groups = new ArrayList<>();
    for ( QueryModel.Filter f : m.filters ) {
      if ( groups.isEmpty() || f.or ) {
        groups.add( new ArrayList<>() );
      }
      groups.get( groups.size() - 1 ).add( condition( m, f ) );
    }
    if ( groups.size() == 1 ) {
      return String.join( "\n  AND ", groups.get( 0 ) );
    }
    List<String> parts = new ArrayList<>();
    for ( List<String> g : groups ) {
      parts.add( g.size() == 1 ? g.get( 0 ) : "(" + String.join( " AND ", g ) + ")" );
    }
    return String.join( "\n   OR ", parts );
  }

  static String condition( QueryModel m, QueryModel.Filter f ) throws ModelException {
    if ( f.operator == null ) {
      throw new ModelException( "Filter on " + f.column + ": pick an operator" );
    }
    String col = qualified( m, f.column );
    if ( f.operator.unary() ) {
      return col + " " + f.operator.sql;
    }
    if ( f.value == null ) {
      throw new ModelException( "Filter on " + f.column + ": enter a value" );
    }
    String type = m.typeOf( f.column );
    switch ( f.operator ) {
      case IN:
      case NOT_IN: {
        List<String> values = new ArrayList<>();
        for ( String v : f.value.split( "," ) ) {
          values.add( literal( v.trim(), type, f.column ) );
        }
        return col + " " + f.operator.sql + " (" + String.join( ", ", values ) + ")";
      }
      case LIKE:
      case NOT_LIKE:
        return "CAST(" + col + " AS VARCHAR) " + f.operator.sql + " " + DuckDB.literal( f.value );
      default:
        return col + " " + f.operator.sql + " " + literal( f.value.trim(), type, f.column );
    }
  }

  /** A typed SQL literal for a value compared with a column of the given DuckDB type. */
  static String literal( String value, String type, String column ) throws ModelException {
    ParquetTypes.Kind kind = type == null ? ParquetTypes.Kind.STRING : ParquetTypes.kindOf( type );
    try {
      switch ( kind ) {
        case INTEGER:
        case UNSIGNED_OR_HUGE_INTEGER:
        case FLOATING:
        case DECIMAL:
          return new BigDecimal( value ).toPlainString();
        case BOOLEAN:
          if ( "true".equalsIgnoreCase( value ) || "y".equalsIgnoreCase( value ) || "1".equals( value ) ) {
            return "true";
          }
          if ( "false".equalsIgnoreCase( value ) || "n".equalsIgnoreCase( value ) || "0".equals( value ) ) {
            return "false";
          }
          throw new ModelException( column + " is true/false, not '" + value + "'" );
        case DATE:
          return "DATE " + DuckDB.literal( LocalDate.parse( value ).toString() );
        case TIMESTAMP:
          return "TIMESTAMP " + DuckDB.literal( timestamp( value ) );
        case TIMESTAMP_TZ:
          return "TIMESTAMPTZ " + DuckDB.literal( timestamp( value ) );
        default:
          return DuckDB.literal( value );
      }
    } catch ( NumberFormatException e ) {
      throw new ModelException( column + " is numeric; '" + value + "' is not a number" );
    } catch ( DateTimeParseException e ) {
      throw new ModelException( column + " is a date; write '" + value + "' as yyyy-MM-dd[ HH:mm:ss]" );
    }
  }

  private static String timestamp( String value ) {
    String v = value.trim();
    if ( v.length() == 10 ) {
      return LocalDate.parse( v ) + " 00:00:00";
    }
    return LocalDateTime.parse( v.replace( ' ', 'T' ) ).toString().replace( 'T', ' ' );
  }

  private static boolean isFolder( String location ) {
    try {
      return !location.contains( "*" ) && Files.isDirectory( Paths.get( location ) );
    } catch ( RuntimeException e ) {
      return false;
    }
  }

  private static String stripSlash( String s ) {
    return s.endsWith( "/" ) || s.endsWith( "\\" ) ? s.substring( 0, s.length() - 1 ) : s;
  }

  private static boolean blank( String s ) {
    return s == null || s.trim().isEmpty();
  }
}
