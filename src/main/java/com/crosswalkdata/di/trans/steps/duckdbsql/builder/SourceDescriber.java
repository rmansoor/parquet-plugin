package com.crosswalkdata.di.trans.steps.duckdbsql.builder;

import com.crosswalkdata.di.trans.steps.parquet.util.ParquetColumn;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowWriter;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.variables.VariableSpace;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;

/** Fills in sources' columns: the stream from the incoming row layout, files with DuckDB's DESCRIBE. */
public final class SourceDescriber {

  private SourceDescriber() {
  }

  /** Guesses a file source's type from its location. */
  public static QueryModel.SourceType guessType( String location ) {
    String l = location == null ? "" : location.toLowerCase( Locale.ROOT );
    try {
      if ( Files.isDirectory( Paths.get( location ) ) ) {
        if ( Files.isDirectory( Paths.get( location, "_delta_log" ) ) ) {
          return QueryModel.SourceType.DELTA;
        }
        if ( Files.isDirectory( Paths.get( location, "metadata" ) ) ) {
          return QueryModel.SourceType.ICEBERG;
        }
        return QueryModel.SourceType.PARQUET;
      }
    } catch ( RuntimeException ignored ) {
      // not a local path: decide by extension
    }
    if ( l.endsWith( ".metadata.json" ) ) {
      return QueryModel.SourceType.ICEBERG;
    }
    if ( l.endsWith( ".csv" ) || l.endsWith( ".csv.gz" ) || l.endsWith( ".tsv" ) || l.endsWith( ".txt" ) ) {
      return QueryModel.SourceType.CSV;
    }
    if ( l.endsWith( ".json" ) || l.endsWith( ".jsonl" ) || l.endsWith( ".ndjson" ) ) {
      return QueryModel.SourceType.JSON;
    }
    return QueryModel.SourceType.PARQUET;
  }

  /** A short alias from a location or name: letters/digits/underscores, starting with a letter. */
  public static String suggestAlias( String location, QueryModel model ) {
    String name = Paths.get( location.replace( '\\', '/' ) ).getFileName() == null ? "src"
      : Paths.get( location.replace( '\\', '/' ) ).getFileName().toString();
    name = name.replaceAll( "\\.(metadata\\.)?(parquet|csv|json|jsonl|ndjson|tsv|txt|gz)$", "" )
      .replaceAll( "[^A-Za-z0-9_]", "_" ).toLowerCase( Locale.ROOT );
    if ( name.isEmpty() || !Character.isLetter( name.charAt( 0 ) ) ) {
      name = "t_" + name;
    }
    String alias = name;
    for ( int i = 2; model.source( alias ) != null; i++ ) {
      alias = name + i;
    }
    return alias;
  }

  /**
   * Describes every source. The stream source becomes an empty table with the incoming layout, so the same
   * connection can then run the generated SQL as a test.
   */
  public static void describeAll( Connection duckDb, QueryModel model, RowMetaInterface incoming, VariableSpace space )
    throws KettleException {
    describeAll( duckDb, model, incoming, space, null );
  }

  /**
   * As {@link #describeAll(Connection, QueryModel, RowMetaInterface, VariableSpace)}, loading sample rows (in the
   * incoming layout) into the stream table so a test shows results from it.
   */
  public static void describeAll( Connection duckDb, QueryModel model, RowMetaInterface incoming, VariableSpace space,
                                  List<Object[]> streamRows ) throws KettleException {
    for ( QueryModel.Source s : model.sources ) {
      s.columns.clear();
      try {
        if ( s.type == QueryModel.SourceType.STREAM ) {
          if ( incoming == null || incoming.isEmpty() ) {
            throw new KettleException( "The step has no incoming fields; remove the stream source or connect a hop" );
          }
          List<ParquetRowWriter.Column> columns = com.crosswalkdata.di.trans.steps.duckdbsql.DuckDBSqlMeta
            .inputColumnsFor( incoming, space );
          try ( ParquetRowWriter table = ParquetRowWriter.loadInto( duckDb, s.location, columns ) ) {
            if ( streamRows != null ) {
              for ( Object[] row : streamRows ) {
                table.write( row );
              }
            }
            table.endLoad();
          }
          for ( ParquetRowWriter.Column c : columns ) {
            s.columns.add( new QueryModel.Column( c.getName(), c.typeDdl() ) );
          }
        } else {
          for ( ParquetColumn c : ParquetColumn.describeQuery( duckDb, "SELECT * FROM " + SqlGenerator.relation( s, true ) ) ) {
            s.columns.add( new QueryModel.Column( c.getName(), c.getType() ) );
          }
        }
      } catch ( SQLException | SqlGenerator.ModelException e ) {
        throw new KettleException( "Source '" + s.alias + "': " + e.getMessage(), e );
      }
    }
  }

  /**
   * Preview rows from the steps before this one, rearranged into the incoming layout (matched by field name) with
   * values in normal storage, ready for the stream table. Fields a sample lacks are left null.
   */
  public static List<Object[]> alignRows( RowMetaInterface incoming, RowMetaInterface sampleMeta, List<Object[]> rows )
    throws KettleException {
    List<Object[]> out = new java.util.ArrayList<>();
    if ( rows == null || sampleMeta == null ) {
      return out;
    }
    int[] from = new int[ incoming.size() ];
    for ( int i = 0; i < from.length; i++ ) {
      from[ i ] = sampleMeta.indexOfValue( incoming.getValueMeta( i ).getName() );
    }
    for ( Object[] row : rows ) {
      Object[] aligned = new Object[ incoming.size() ];
      for ( int i = 0; i < from.length; i++ ) {
        if ( from[ i ] >= 0 && from[ i ] < row.length ) {
          aligned[ i ] = sampleMeta.getValueMeta( from[ i ] ).convertToNormalStorageType( row[ from[ i ] ] );
        }
      }
      out.add( aligned );
    }
    return out;
  }
}
