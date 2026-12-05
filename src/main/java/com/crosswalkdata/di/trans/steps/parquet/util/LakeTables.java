package com.crosswalkdata.di.trans.steps.parquet.util;

import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.logging.LogChannelInterface;
import org.pentaho.di.core.variables.VariableSpace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Builds the DuckDB relation for Delta Lake and Apache Iceberg tables, read with the bundled (offline) extensions.
 * Several tables are combined by column name.
 */
public final class LakeTables {

  /** Table formats the input step reads. The name is what transformations store; never rename it. */
  public enum Format { PARQUET, DELTA, ICEBERG }

  private static final Pattern METADATA = Pattern.compile( "^(?:v)?(\\d+)(?:-.*)?\\.metadata\\.json$" );

  private LakeTables() {
  }

  public static Format format( String configured ) {
    try {
      return configured == null || configured.trim().isEmpty() ? Format.PARQUET
        : Format.valueOf( configured.trim().toUpperCase( Locale.ROOT ) );
    } catch ( IllegalArgumentException e ) {
      return null;
    }
  }

  /** The {@code FROM} relation for the configured table locations. */
  public static String relation( Format format, String[] entries, VariableSpace space, LogChannelInterface log )
    throws KettleException {
    List<String> scans = new ArrayList<>();
    for ( String entry : entries == null ? new String[ 0 ] : entries ) {
      String location = entry == null ? "" : space.environmentSubstitute( entry ).trim();
      if ( location.isEmpty() ) {
        continue;
      }
      Path path = localPath( location );
      scans.add( format == Format.DELTA ? delta( path ) : iceberg( path, log ) );
    }
    if ( scans.isEmpty() ) {
      throw new KettleException( "No " + label( format ) + " table is configured" );
    }
    if ( scans.size() == 1 ) {
      return scans.get( 0 );
    }
    StringBuilder union = new StringBuilder( "(" );
    for ( int i = 0; i < scans.size(); i++ ) {
      union.append( i == 0 ? "" : " UNION ALL BY NAME " ).append( "SELECT * FROM " ).append( scans.get( i ) );
    }
    return union.append( ") AS lake_tables" ).toString();
  }

  private static String delta( Path table ) throws KettleException {
    if ( !Files.isDirectory( table.resolve( "_delta_log" ) ) ) {
      throw new KettleException( "Not a Delta Lake table (no _delta_log folder): " + table );
    }
    return "delta_scan(" + DuckDB.literal( table.toString() ) + ")";
  }

  /**
   * An Iceberg table folder or metadata file. Without a {@code version-hint.text} (tables written through a catalog)
   * the highest-numbered metadata file is used. Moved tables are supported.
   */
  public static String iceberg( Path location, LogChannelInterface log ) throws KettleException {
    Path table;
    String version;
    String name = location.getFileName() == null ? "" : location.getFileName().toString();
    if ( name.endsWith( ".metadata.json" ) && Files.isRegularFile( location ) ) {
      table = location.getParent() == null ? null : location.getParent().getParent();
      version = name.substring( 0, name.length() - ".metadata.json".length() );
    } else {
      table = location;
      Path metadata = table.resolve( "metadata" );
      if ( !Files.isDirectory( metadata ) ) {
        throw new KettleException( "Not an Iceberg table (no metadata folder): " + table );
      }
      if ( Files.isRegularFile( metadata.resolve( "version-hint.text" ) ) ) {
        version = null;
      } else {
        Path latest = latestMetadata( metadata );
        version = latest.getFileName().toString().replace( ".metadata.json", "" );
        if ( log != null ) {
          log.logDetailed( "Iceberg table " + table + " has no version hint; reading " + latest.getFileName() );
        }
      }
    }
    if ( table == null ) {
      throw new KettleException( "Cannot find the Iceberg table folder for " + location );
    }
    return "iceberg_scan(" + DuckDB.literal( table.toString() )
      + ( version == null ? "" : ", version := " + DuckDB.literal( version ) ) + ", allow_moved_paths := true)";
  }

  private static Path latestMetadata( Path metadata ) throws KettleException {
    try ( Stream<Path> files = Files.list( metadata ) ) {
      return files.filter( p -> METADATA.matcher( p.getFileName().toString() ).matches() )
        .max( Comparator.comparingLong( p -> {
          Matcher m = METADATA.matcher( p.getFileName().toString() );
          return m.matches() ? Long.parseLong( m.group( 1 ) ) : -1L;
        } ) )
        .orElseThrow( () -> new KettleException( "No Iceberg metadata files in " + metadata ) );
    } catch ( IOException e ) {
      throw new KettleException( "Unable to list " + metadata + ": " + e.getMessage(), e );
    }
  }

  /** Lake tables are read from local (or mounted) storage. */
  private static Path localPath( String location ) throws KettleException {
    String path = location;
    if ( path.startsWith( "file://" ) ) {
      path = path.substring( "file://".length() );
      if ( path.matches( "^/[A-Za-z]:/.*" ) ) {
        path = path.substring( 1 );
      }
    } else if ( path.matches( "^[a-zA-Z][a-zA-Z0-9+.-]+://.*" ) ) {
      throw new KettleException( "Delta Lake and Iceberg tables are read from local or mounted storage; '" + location
        + "' is a remote location" );
    }
    Path p = Paths.get( path );
    if ( !Files.exists( p ) ) {
      throw new KettleException( "Table not found: " + location );
    }
    return p;
  }

  /** Explains a failure to load the lake extensions, which only happens when the plugin was built without them. */
  public static KettleException explain( Format format, Exception e ) {
    String message = e.getMessage() == null ? "" : e.getMessage();
    if ( message.toLowerCase( Locale.ROOT ).contains( "extension" ) && DuckDB.bundledExtensions() == null ) {
      return new KettleException( label( format ) + " tables need the DuckDB extensions bundled with the plugin "
        + "(the duckdb_extensions folder is missing; rebuild without -Dduckdb.extensions.skip)", e );
    }
    return new KettleException( "Unable to read the " + label( format ) + " table: " + message, e );
  }

  static String label( Format format ) {
    return format == Format.DELTA ? "Delta Lake" : format == Format.ICEBERG ? "Iceberg" : "Parquet";
  }
}
