package org.crosswalkdata.pdi.parquet.duckdb.core;

import org.apache.commons.vfs2.FileObject;
import org.apache.commons.vfs2.FileType;
import org.apache.commons.vfs2.Selectors;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.logging.LogChannelInterface;
import org.pentaho.di.core.variables.VariableSpace;
import org.pentaho.di.core.vfs.KettleVFS;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Turns the file entries configured on the input step into paths DuckDB can read.
 *
 * <ul>
 *   <li>Local files are passed through; local folders become a recursive {@code **}{@code /*.parquet} glob.</li>
 *   <li>Local globs ({@code *}, {@code ?}, {@code [..]}) are passed to DuckDB unchanged.</li>
 *   <li>Every other PDI VFS location (S3, HDFS, SFTP, pvfs, ...) is copied to a private temporary folder through PDI's
 *       own VFS, so PDI connections and credentials apply and DuckDB never needs network extensions or Hadoop.
 *       Folder structure is kept so Hive-style partition folders still work.</li>
 * </ul>
 */
public final class ParquetSources implements AutoCloseable {

  private final List<String> paths = new ArrayList<>();
  /** Local copy prefix to the original location, used to report the real source file name. */
  private final Map<String, String> originalPrefixes = new LinkedHashMap<>();
  private Path tempDirectory;

  private ParquetSources() {
  }

  /** The paths to pass to {@code read_parquet}; empty when nothing matched and missing input is allowed. */
  public List<String> paths() {
    return Collections.unmodifiableList( paths );
  }

  public boolean isEmpty() {
    return paths.isEmpty();
  }

  /** Maps a file name reported by DuckDB back to the location the user configured. */
  public String originalName( String duckDbFileName ) {
    if ( duckDbFileName == null ) {
      return null;
    }
    for ( Map.Entry<String, String> prefix : originalPrefixes.entrySet() ) {
      if ( duckDbFileName.startsWith( prefix.getKey() ) ) {
        String rest = duckDbFileName.substring( prefix.getKey().length() ).replace( File.separatorChar, '/' );
        return prefix.getValue() + rest;
      }
    }
    return duckDbFileName;
  }

  /**
   * Resolves the configured entries.
   *
   * @param entries      configured file, folder or glob entries; variables are substituted
   * @param allowMissing when true, entries that match nothing are skipped instead of failing the step
   */
  public static ParquetSources resolve( String[] entries, VariableSpace space, Connection duckDb, boolean allowMissing,
                                        LogChannelInterface log ) throws KettleException {
    ParquetSources sources = new ParquetSources();
    try {
      int remoteIndex = 0;
      for ( String entry : entries == null ? new String[ 0 ] : entries ) {
        String location = entry == null ? "" : space.environmentSubstitute( entry ).trim();
        if ( location.isEmpty() ) {
          continue;
        }
        if ( isGlob( location ) ) {
          String local = localGlob( location );
          if ( local == null ) {
            throw new KettleException( "Wildcards are only supported for local files: " + location );
          }
          if ( countGlobMatches( duckDb, local ) == 0 ) {
            missing( location, allowMissing, log );
          } else {
            sources.paths.add( local );
          }
          continue;
        }

        FileObject file = KettleVFS.getFileObject( location, space );
        if ( !file.exists() ) {
          missing( location, allowMissing, log );
          continue;
        }
        if ( "file".equals( file.getName().getScheme() ) ) {
          Path local = Paths.get( file.getURL().toURI() );
          if ( file.getType() == FileType.FOLDER ) {
            String glob = local + File.separator + "**" + File.separator + "*.parquet";
            if ( countGlobMatches( duckDb, glob ) == 0 ) {
              missing( location, allowMissing, log );
            } else {
              sources.paths.add( glob );
            }
          } else {
            sources.paths.add( local.toString() );
          }
        } else {
          Path copy = sources.temp().resolve( String.valueOf( remoteIndex++ ) );
          int copied = copyRemote( file, copy, log );
          if ( copied == 0 ) {
            missing( location, allowMissing, log );
          } else if ( file.getType() == FileType.FOLDER ) {
            sources.paths.add( copy + File.separator + "**" + File.separator + "*.parquet" );
            sources.originalPrefixes.put( copy + File.separator, withSlash( location ) );
          } else {
            Path target = copy.resolve( file.getName().getBaseName() );
            sources.paths.add( target.toString() );
            sources.originalPrefixes.put( target.toString(), location );
          }
        }
      }
      return sources;
    } catch ( KettleException e ) {
      sources.close();
      throw e;
    } catch ( IOException | URISyntaxException | SQLException e ) {
      sources.close();
      throw new KettleException( "Unable to locate the Parquet input files: " + e.getMessage(), e );
    }
  }

  @Override
  public void close() {
    if ( tempDirectory == null ) {
      return;
    }
    try ( Stream<Path> walk = Files.walk( tempDirectory ) ) {
      walk.sorted( Comparator.reverseOrder() ).forEach( p -> p.toFile().delete() );
    } catch ( IOException ignored ) {
      // best effort: the folder lives under java.io.tmpdir
    }
    tempDirectory = null;
  }

  private Path temp() throws IOException {
    if ( tempDirectory == null ) {
      tempDirectory = Files.createTempDirectory( "pdi-duckdb-parquet-in-" );
    }
    return tempDirectory;
  }

  private static int copyRemote( FileObject source, Path target, LogChannelInterface log ) throws IOException {
    if ( source.getType() != FileType.FOLDER ) {
      Files.createDirectories( target );
      copyFile( source, target.resolve( source.getName().getBaseName() ) );
      log.logDetailed( "Copied " + source.getName().getFriendlyURI() + " for local Parquet reading" );
      return 1;
    }
    int copied = 0;
    FileObject[] files = source.findFiles( Selectors.SELECT_FILES );
    for ( FileObject file : files == null ? new FileObject[ 0 ] : files ) {
      if ( !file.getName().getBaseName().toLowerCase( Locale.ROOT ).endsWith( ".parquet" ) ) {
        continue;
      }
      String relative = source.getName().getRelativeName( file.getName() );
      Path destination = target.resolve( relative.replace( '/', File.separatorChar ) ).normalize();
      if ( !destination.startsWith( target ) ) {
        throw new IOException( "Refusing to copy a file outside the staging folder: " + relative );
      }
      Files.createDirectories( destination.getParent() );
      copyFile( file, destination );
      copied++;
    }
    log.logDetailed( "Copied " + copied + " Parquet file(s) from " + source.getName().getFriendlyURI() );
    return copied;
  }

  private static void copyFile( FileObject source, Path destination ) throws IOException {
    try ( InputStream in = source.getContent().getInputStream() ) {
      Files.copy( in, destination, StandardCopyOption.REPLACE_EXISTING );
    }
  }

  private static long countGlobMatches( Connection duckDb, String glob ) throws SQLException {
    try ( Statement statement = duckDb.createStatement();
          ResultSet rs = statement.executeQuery( "SELECT count(*) FROM glob(" + DuckDb.literal( glob ) + ")" ) ) {
      return rs.next() ? rs.getLong( 1 ) : 0;
    }
  }

  private static void missing( String location, boolean allowMissing, LogChannelInterface log )
    throws KettleException {
    if ( !allowMissing ) {
      throw new KettleException( "No Parquet files found at " + location );
    }
    log.logBasic( "No Parquet files found at " + location + "; skipping it" );
  }

  static boolean isGlob( String location ) {
    String path = location.replaceFirst( "^[a-zA-Z][a-zA-Z0-9+.-]*://", "" );
    return path.contains( "*" ) || path.contains( "?" ) || path.contains( "[" );
  }

  /** The local file-system form of a glob, or {@code null} if it names a non-local location. */
  static String localGlob( String location ) {
    if ( location.startsWith( "file:///" ) ) {
      String rest = location.substring( "file://".length() );
      // file:///C:/data/*.parquet -> C:/data/*.parquet on Windows
      return rest.matches( "^/[A-Za-z]:/.*" ) ? rest.substring( 1 ) : rest;
    }
    if ( location.startsWith( "file:" ) && !location.startsWith( "file://" ) ) {
      return location.substring( "file:".length() );
    }
    return location.matches( "^[a-zA-Z][a-zA-Z0-9+.-]+://.*" ) ? null : location;
  }

  private static String withSlash( String location ) {
    return location.endsWith( "/" ) ? location : location + "/";
  }
}
