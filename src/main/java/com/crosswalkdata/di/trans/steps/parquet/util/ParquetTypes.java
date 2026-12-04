package com.crosswalkdata.di.trans.steps.parquet.util;

import org.pentaho.di.core.row.ValueMetaInterface;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Maps between DuckDB's view of Parquet column types and PDI value types. */
public final class ParquetTypes {

  /** The DuckDB column types the output step can write. Blank means "derive from the PDI type". */
  public static final String[] OUTPUT_TYPES = {
    "VARCHAR", "BOOLEAN", "TINYINT", "SMALLINT", "INTEGER", "BIGINT", "FLOAT", "DOUBLE", "DECIMAL", "DATE",
    "TIMESTAMP", "TIMESTAMP WITH TIME ZONE", "BLOB" };

  /** Matches the precision and scale used when a BigNumber field has none. */
  public static final int DEFAULT_DECIMAL_PRECISION = 20;
  public static final int DEFAULT_DECIMAL_SCALE = 10;
  public static final int MAX_DECIMAL_PRECISION = 38;

  private static final Pattern DECIMAL = Pattern.compile( "(?:DECIMAL|NUMERIC)\\s*\\(\\s*(\\d+)\\s*,\\s*(\\d+)\\s*\\)" );

  /** Broad families of DuckDB types; each family is read the same way. */
  public enum Kind {
    BOOLEAN, INTEGER, UNSIGNED_OR_HUGE_INTEGER, FLOATING, DECIMAL, STRING, DATE, TIME, TIMESTAMP, TIMESTAMP_TZ, BINARY,
    OTHER
  }

  private ParquetTypes() {
  }

  public static Kind kindOf( String duckDbType ) {
    String type = normalise( duckDbType );
    if ( type.endsWith( "]" ) || type.startsWith( "STRUCT" ) || type.startsWith( "MAP" ) || type.startsWith( "UNION" ) ) {
      return Kind.OTHER;
    }
    if ( type.startsWith( "DECIMAL" ) || type.startsWith( "NUMERIC" ) ) {
      return Kind.DECIMAL;
    }
    switch ( type ) {
      case "BOOLEAN":
        return Kind.BOOLEAN;
      case "TINYINT":
      case "SMALLINT":
      case "INTEGER":
      case "BIGINT":
      case "UTINYINT":
      case "USMALLINT":
      case "UINTEGER":
      // sum() and count() over integers return HUGEINT; reading it as a PDI Integer (CAST AS BIGINT) is what users
      // expect, and a value beyond the 64-bit range fails with a clear error instead of being silently wrong.
      case "HUGEINT":
        return Kind.INTEGER;
      case "UBIGINT":
      case "UHUGEINT":
        return Kind.UNSIGNED_OR_HUGE_INTEGER;
      case "FLOAT":
      case "REAL":
      case "DOUBLE":
        return Kind.FLOATING;
      case "VARCHAR":
        return Kind.STRING;
      case "DATE":
        return Kind.DATE;
      case "TIME":
      case "TIME WITH TIME ZONE":
      case "TIME_NS":
        return Kind.TIME;
      case "TIMESTAMP":
      case "TIMESTAMP_S":
      case "TIMESTAMP_MS":
      case "TIMESTAMP_NS":
        return Kind.TIMESTAMP;
      case "TIMESTAMP WITH TIME ZONE":
        return Kind.TIMESTAMP_TZ;
      case "BLOB":
        return Kind.BINARY;
      default:
        return Kind.OTHER;
    }
  }

  /** The PDI type suggested by "Get fields" for a Parquet column. */
  public static int suggestedKettleType( String duckDbType ) {
    switch ( kindOf( duckDbType ) ) {
      case BOOLEAN:
        return ValueMetaInterface.TYPE_BOOLEAN;
      case INTEGER:
        return ValueMetaInterface.TYPE_INTEGER;
      case UNSIGNED_OR_HUGE_INTEGER:
      case DECIMAL:
        return ValueMetaInterface.TYPE_BIGNUMBER;
      case FLOATING:
        return ValueMetaInterface.TYPE_NUMBER;
      case DATE:
        return ValueMetaInterface.TYPE_DATE;
      case TIMESTAMP:
      case TIMESTAMP_TZ:
        return ValueMetaInterface.TYPE_TIMESTAMP;
      case BINARY:
        return ValueMetaInterface.TYPE_BINARY;
      default:
        return ValueMetaInterface.TYPE_STRING;
    }
  }

  /** Decimal precision, or -1 when the type is not a decimal with explicit precision. */
  public static int decimalPrecision( String duckDbType ) {
    Matcher m = DECIMAL.matcher( normalise( duckDbType ) );
    return m.matches() ? Integer.parseInt( m.group( 1 ) ) : -1;
  }

  /** Decimal scale, or -1 when the type is not a decimal with explicit scale. */
  public static int decimalScale( String duckDbType ) {
    Matcher m = DECIMAL.matcher( normalise( duckDbType ) );
    return m.matches() ? Integer.parseInt( m.group( 2 ) ) : -1;
  }

  /**
   * The column type written for a PDI field when the output field leaves the Parquet type blank. Dates and timestamps
   * are instants in PDI, so they are written UTC-adjusted ({@code TIMESTAMP WITH TIME ZONE}), which every Parquet
   * reader understands as an absolute point in time.
   */
  public static String defaultOutputType( int kettleType ) {
    switch ( kettleType ) {
      case ValueMetaInterface.TYPE_INTEGER:
        return "BIGINT";
      case ValueMetaInterface.TYPE_NUMBER:
        return "DOUBLE";
      case ValueMetaInterface.TYPE_BIGNUMBER:
        return "DECIMAL";
      case ValueMetaInterface.TYPE_BOOLEAN:
        return "BOOLEAN";
      case ValueMetaInterface.TYPE_DATE:
      case ValueMetaInterface.TYPE_TIMESTAMP:
        return "TIMESTAMP WITH TIME ZONE";
      case ValueMetaInterface.TYPE_BINARY:
        return "BLOB";
      default:
        return "VARCHAR";
    }
  }

  /** Accepts a configured output type (case-insensitive), or returns {@code null} if it is not supported. */
  public static String canonicalOutputType( String configured ) {
    if ( configured == null ) {
      return null;
    }
    String type = normalise( configured );
    if ( type.equals( "TIMESTAMPTZ" ) ) {
      return "TIMESTAMP WITH TIME ZONE";
    }
    for ( String candidate : OUTPUT_TYPES ) {
      if ( candidate.equals( type ) ) {
        return candidate;
      }
    }
    return null;
  }

  static String normalise( String type ) {
    return type == null ? "" : type.trim().replaceAll( "\\s+", " " ).toUpperCase( Locale.ROOT );
  }
}
