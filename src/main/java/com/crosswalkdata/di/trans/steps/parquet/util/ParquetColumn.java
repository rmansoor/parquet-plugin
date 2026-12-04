package com.crosswalkdata.di.trans.steps.parquet.util;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/** A column of a Parquet data set as DuckDB sees it. */
public final class ParquetColumn {
  private final String name;
  private final String type;

  public ParquetColumn( String name, String type ) {
    this.name = name;
    this.type = type;
  }

  public String getName() {
    return name;
  }

  /** The DuckDB type, for example {@code VARCHAR}, {@code DECIMAL(18,2)} or {@code TIMESTAMP WITH TIME ZONE}. */
  public String getType() {
    return type;
  }

  /** Reads the schema of the given files without reading their data. */
  public static List<ParquetColumn> describe( Connection duckDb, List<String> paths, boolean unionByName,
                                              boolean hivePartitioning ) throws SQLException {
    List<ParquetColumn> columns = new ArrayList<>();
    String sql = "DESCRIBE SELECT * FROM " + readParquet( paths, unionByName, hivePartitioning, null );
    try ( Statement statement = duckDb.createStatement(); ResultSet rs = statement.executeQuery( sql ) ) {
      while ( rs.next() ) {
        columns.add( new ParquetColumn( rs.getString( "column_name" ), rs.getString( "column_type" ) ) );
      }
    }
    return columns;
  }

  /** The result columns of a query, without running it. */
  public static List<ParquetColumn> describeQuery( Connection duckDb, String sql ) throws SQLException {
    List<ParquetColumn> columns = new ArrayList<>();
    try ( Statement statement = duckDb.createStatement();
          ResultSet rs = statement.executeQuery( "DESCRIBE " + stripTerminator( sql ) ) ) {
      while ( rs.next() ) {
        columns.add( new ParquetColumn( rs.getString( "column_name" ), rs.getString( "column_type" ) ) );
      }
    }
    return columns;
  }

  /** Removes trailing semicolons and whitespace, so a query can be embedded as a subquery. */
  public static String stripTerminator( String sql ) {
    String s = sql == null ? "" : sql.trim();
    while ( s.endsWith( ";" ) ) {
      s = s.substring( 0, s.length() - 1 ).trim();
    }
    return s;
  }

  /** The {@code read_parquet(...)} table function call for the given options. */
  static String readParquet( List<String> paths, boolean unionByName, boolean hivePartitioning,
                             String filenameColumn ) {
    StringBuilder sql = new StringBuilder( "read_parquet(" ).append( DuckDB.pathList( paths ) );
    sql.append( ", union_by_name = " ).append( unionByName );
    sql.append( ", hive_partitioning = " ).append( hivePartitioning );
    if ( filenameColumn != null ) {
      sql.append( ", filename = " ).append( DuckDB.literal( filenameColumn ) );
    }
    return sql.append( ')' ).toString();
  }

  @Override
  public String toString() {
    return name + " " + type;
  }
}
