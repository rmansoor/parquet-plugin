package com.crosswalkdata.di.trans.steps.duckdbsql.builder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What the visual query builder collects: sources (the incoming stream and files), joins, output columns with
 * optional aggregates, filters, sort order and a row limit. {@link SqlGenerator} turns it into DuckDB SQL.
 */
public class QueryModel {

  /** Where a source's rows come from. */
  public enum SourceType { STREAM, PARQUET, CSV, JSON, DELTA, ICEBERG }

  public enum JoinType {
    INNER( "JOIN" ), LEFT( "LEFT JOIN" ), RIGHT( "RIGHT JOIN" ), FULL( "FULL OUTER JOIN" );

    final String sql;

    JoinType( String sql ) {
      this.sql = sql;
    }
  }

  public enum Aggregate {
    NONE( null ), SUM( "sum" ), AVG( "avg" ), MIN( "min" ), MAX( "max" ), COUNT( "count" ),
    COUNT_DISTINCT( "count" );

    final String function;

    Aggregate( String function ) {
      this.function = function;
    }
  }

  public enum Operator {
    EQ( "=" ), NE( "<>" ), LT( "<" ), LE( "<=" ), GT( ">" ), GE( ">=" ), LIKE( "LIKE" ), NOT_LIKE( "NOT LIKE" ),
    IN( "IN" ), NOT_IN( "NOT IN" ), IS_NULL( "IS NULL" ), IS_NOT_NULL( "IS NOT NULL" );

    final String sql;

    Operator( String sql ) {
      this.sql = sql;
    }

    public String label() {
      return sql;
    }

    /** True when the operator takes no value. */
    public boolean unary() {
      return this == IS_NULL || this == IS_NOT_NULL;
    }

    public static Operator of( String text ) {
      if ( text == null ) {
        return null;
      }
      String t = text.trim().toUpperCase( Locale.ROOT );
      for ( Operator o : values() ) {
        if ( o.sql.equals( t ) || o.name().equals( t ) || ( "!=".equals( t ) && o == NE ) ) {
          return o;
        }
      }
      return null;
    }
  }

  /** A column of a source, with its DuckDB type. */
  public static final class Column {
    public final String name;
    public final String type;

    public Column( String name, String type ) {
      this.name = name;
      this.type = type;
    }
  }

  /** A source: an alias, where its rows come from, and its columns. */
  public static final class Source {
    public String alias;
    public SourceType type;
    /** File/folder/table location; for STREAM the input table name. */
    public String location;
    /** The location with variables resolved, for reading columns and testing; null when it has none. */
    public String resolved;

    /** The location to read now: resolved if variables were substituted, else as entered. */
    public String readable() {
      return resolved == null ? location : resolved;
    }
    public final List<Column> columns = new ArrayList<>();

    public Source( String alias, SourceType type, String location ) {
      this.alias = alias;
      this.type = type;
      this.location = location;
    }

    public Column column( String name ) {
      for ( Column c : columns ) {
        if ( c.name.equalsIgnoreCase( name ) ) {
          return c;
        }
      }
      return null;
    }
  }

  /** Joins {@link #right} to the sources before it on one or more key pairs. */
  public static final class Join {
    public JoinType type = JoinType.INNER;
    public String right;
    /** Pairs of qualified columns: {"o.customer_id", "c.customer_id"}. */
    public final List<String[]> keys = new ArrayList<>();

    public Join( JoinType type, String right ) {
      this.type = type;
      this.right = right;
    }
  }

  /** An output column: a qualified column (alias.column) or an expression, an aggregate and an output name. */
  public static final class Output {
    public String column;
    public String expression;
    public Aggregate aggregate = Aggregate.NONE;
    public String name;

    public Output( String column, Aggregate aggregate, String name ) {
      this.column = column;
      this.aggregate = aggregate == null ? Aggregate.NONE : aggregate;
      this.name = name;
    }

    public static Output expression( String expression, String name ) {
      Output o = new Output( null, Aggregate.NONE, name );
      o.expression = expression;
      return o;
    }
  }

  /**
   * A filter row: qualified column, operator and value (a comma-separated list for IN). {@link #or} joins it to the
   * filter before it with OR instead of AND; AND binds tighter, so "a AND b OR c" means "(a AND b) OR c".
   */
  public static final class Filter {
    public String column;
    public Operator operator;
    public String value;
    public boolean or;

    public Filter( String column, Operator operator, String value ) {
      this.column = column;
      this.operator = operator;
      this.value = value;
    }

    public Filter( boolean or, String column, Operator operator, String value ) {
      this( column, operator, value );
      this.or = or;
    }
  }

  /** An ORDER BY entry: an output name or qualified column. */
  public static final class Sort {
    public String column;
    public boolean descending;

    public Sort( String column, boolean descending ) {
      this.column = column;
      this.descending = descending;
    }
  }

  public final List<Source> sources = new ArrayList<>();
  public final List<Join> joins = new ArrayList<>();
  public final List<Output> outputs = new ArrayList<>();
  public final List<Filter> filters = new ArrayList<>();
  public final List<Sort> sorts = new ArrayList<>();
  public boolean distinct;
  public long limit;

  public Source source( String alias ) {
    for ( Source s : sources ) {
      if ( s.alias.equalsIgnoreCase( alias ) ) {
        return s;
      }
    }
    return null;
  }

  /** Every column as "alias.column", for the builder's pick lists. */
  public List<String> qualifiedColumns() {
    List<String> out = new ArrayList<>();
    for ( Source s : sources ) {
      for ( Column c : s.columns ) {
        out.add( s.alias + "." + c.name );
      }
    }
    return out;
  }

  /** The type of a qualified column, or null if unknown. */
  public String typeOf( String qualified ) {
    if ( qualified == null || !qualified.contains( "." ) ) {
      return null;
    }
    int dot = qualified.indexOf( '.' );
    Source s = source( qualified.substring( 0, dot ) );
    Column c = s == null ? null : s.column( qualified.substring( dot + 1 ) );
    return c == null ? null : c.type;
  }
}
