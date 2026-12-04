package com.crosswalkdata.di.trans.steps.parquet.util;

import org.duckdb.DuckDBDriver;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

/**
 * Opens embedded, in-memory DuckDB connections and builds the SQL fragments the steps need.
 *
 * <p>The driver is instantiated directly instead of going through {@code DriverManager}: PDI loads each plugin in
 * its own class loader, and {@code DriverManager} only sees drivers visible to the caller's loader.</p>
 */
public final class DuckDB {

  private DuckDB() {
  }

  /**
   * Opens a private in-memory database.
   *
   * @param tempDirectory where DuckDB may spill data that does not fit in memory; {@code null} keeps DuckDB's default
   * @param memoryLimit   a DuckDB memory limit such as {@code 4GB}; blank keeps DuckDB's default (80% of RAM)
   */
  public static Connection open( Path tempDirectory, String memoryLimit ) throws SQLException {
    Properties properties = new Properties();
    // Results are fetched incrementally instead of being materialised before the first row is returned.
    properties.setProperty( DuckDBDriver.JDBC_STREAM_RESULTS, "true" );
    Connection connection = new DuckDBDriver().connect( "jdbc:duckdb:", properties );
    if ( connection == null ) {
      throw new SQLException( "The DuckDB driver did not accept the in-memory connection URL" );
    }
    try ( Statement statement = connection.createStatement() ) {
      // Parquet support is built into the driver. Never download extensions at run time: PDI servers are often
      // offline, and fetching code during a transformation is not something an operator expects.
      statement.execute( "SET autoinstall_known_extensions = false" );
      // Run the session in UTC so results never depend on the server's time zone (for example the text form of a
      // TIMESTAMP WITH TIME ZONE read into a String field). Date/time values themselves are read as epoch
      // microseconds, see ParquetRowReader.
      statement.execute( "SET TimeZone = 'UTC'" );
      // Use the signed Delta Lake / Iceberg extensions bundled with the plugin, so they work offline.
      Path extensions = bundledExtensions();
      if ( extensions != null ) {
        statement.execute( "SET extension_directory = " + literal( extensions.toString() ) );
      }
      if ( tempDirectory != null ) {
        statement.execute( "SET temp_directory = " + literal( tempDirectory.toString() ) );
      }
      if ( memoryLimit != null && !memoryLimit.trim().isEmpty() ) {
        statement.execute( "SET memory_limit = " + literal( memoryLimit.trim() ) );
      }
    } catch ( SQLException e ) {
      connection.close();
      throw e;
    }
    return connection;
  }

  /** System property that points to an extension folder instead of the one bundled with the plugin. */
  public static final String EXTENSIONS_PROPERTY = "crosswalk.duckdb.extensions";

  /**
   * The folder of bundled DuckDB extensions ({@code <version>/<platform>/<name>.duckdb_extension}), next to the plugin
   * jar ({@code duckdb_extensions/}) or, in a development build, in {@code target/}. Null when there is none.
   */
  public static Path bundledExtensions() {
    String override = System.getProperty( EXTENSIONS_PROPERTY );
    if ( override != null && !override.trim().isEmpty() ) {
      return java.nio.file.Paths.get( override.trim() );
    }
    try {
      Path code = java.nio.file.Paths.get( DuckDB.class.getProtectionDomain().getCodeSource().getLocation().toURI() );
      Path base = code.getParent(); // plugin folder for the jar; target/ for target/classes
      Path dir = base == null ? null : base.resolve( "duckdb_extensions" );
      return dir != null && java.nio.file.Files.isDirectory( dir ) ? dir : null;
    } catch ( Exception e ) {
      return null;
    }
  }

  /** Quotes a SQL string literal. */
  public static String literal( String value ) {
    return "'" + value.replace( "'", "''" ) + "'";
  }

  /** Quotes a SQL identifier, so any Parquet column name (spaces, dots, keywords) can be referenced. */
  public static String identifier( String name ) {
    return "\"" + name.replace( "\"", "\"\"" ) + "\"";
  }

  /** A DuckDB list literal of file paths, suitable as the first argument of {@code read_parquet}. */
  public static String pathList( List<String> paths ) {
    return paths.stream().map( DuckDB::literal ).collect( Collectors.joining( ", ", "[", "]" ) );
  }
}
