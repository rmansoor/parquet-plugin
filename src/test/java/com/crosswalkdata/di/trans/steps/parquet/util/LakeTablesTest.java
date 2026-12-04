package com.crosswalkdata.di.trans.steps.parquet.util;

import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.di.core.KettleClientEnvironment;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.logging.LogChannel;
import org.pentaho.di.core.row.value.ValueMetaBigNumber;
import org.pentaho.di.core.row.value.ValueMetaDate;
import org.pentaho.di.core.row.value.ValueMetaInteger;
import org.pentaho.di.core.row.value.ValueMetaString;
import org.pentaho.di.core.variables.Variables;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Reads the sample Delta Lake and Iceberg tables with the bundled extensions (no network). */
public class LakeTablesTest {

  private static final Path LAKE = Paths.get( "samples/data/lake" ).toAbsolutePath();

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  @BeforeClass
  public static void init() throws Exception {
    KettleClientEnvironment.init();
    Assume.assumeTrue( "built with -Dduckdb.extensions.skip", DuckDB.bundledExtensions() != null );
  }

  private static List<Object[]> read( LakeTables.Format format, String table, List<ParquetRowReader.Field> fields )
    throws Exception {
    List<Object[]> rows = new ArrayList<>();
    try ( Connection duckDb = DuckDB.open( null, null );
          ParquetRowReader reader = ParquetRowReader.openTable( duckDb,
            LakeTables.relation( format, new String[] { table }, new Variables(), new LogChannel( "test" ) ), fields, 0 ) ) {
      Object[] r;
      while ( ( r = reader.next() ) != null ) {
        rows.add( r );
      }
    }
    return rows;
  }

  @Test
  public void deltaReadsTheLatestVersion() throws Exception {
    List<ParquetRowReader.Field> fields = new ArrayList<>();
    fields.add( new ParquetRowReader.Field( "sku", new ValueMetaString( "sku" ) ) );
    fields.add( new ParquetRowReader.Field( "category", new ValueMetaString( "category" ) ) );
    fields.add( new ParquetRowReader.Field( "list_price", new ValueMetaBigNumber( "list_price" ) ) );
    List<Object[]> rows = read( LakeTables.Format.DELTA, LAKE.resolve( "products_delta" ).toString(), fields );
    assertEquals( 60, rows.size() );
    // version 1 raised Electronics prices by 10%: SKU-0005 (Electronics) was 9.91 in version 0
    try ( Connection duckDb = DuckDB.open( null, null );
          java.sql.Statement s = duckDb.createStatement();
          java.sql.ResultSet original = s.executeQuery( "SELECT list_price FROM '" + LAKE.getParent()
            .resolve( "products.parquet" ) + "' WHERE sku = 'SKU-0005'" ) ) {
      original.next();
      BigDecimal before = original.getBigDecimal( 1 );
      Object[] sku5 = rows.stream().filter( r -> "SKU-0005".equals( r[ 0 ] ) ).findFirst().orElseThrow();
      assertEquals( "Electronics", sku5[ 1 ] );
      assertTrue( "latest version has the raised price", ( (BigDecimal) sku5[ 2 ] ).compareTo( before ) > 0 );
    }
  }

  @Test
  public void icebergWithoutVersionHintEvenAfterTheTableMoved() throws Exception {
    Path moved = folder.getRoot().toPath().resolve( "moved" );
    copy( LAKE.resolve( "iceberg_warehouse" ), moved );
    List<ParquetRowReader.Field> fields = new ArrayList<>();
    fields.add( new ParquetRowReader.Field( "customer_id", new ValueMetaInteger( "customer_id" ) ) );
    fields.add( new ParquetRowReader.Field( "signup_date", new ValueMetaDate( "signup_date" ) ) );
    List<Object[]> rows = read( LakeTables.Format.ICEBERG, moved.resolve( "sales/customers" ).toString(), fields );
    assertEquals( 500, rows.size() );
    assertEquals( 500L, rows.stream().map( r -> r[ 0 ] ).distinct().count() );
  }

  @Test
  public void icebergMetadataFileAndUnionOfTables() throws Exception {
    Path metadata;
    try ( Stream<Path> files = Files.list( LAKE.resolve( "iceberg_warehouse/sales/customers/metadata" ) ) ) {
      metadata = files.filter( p -> p.toString().endsWith( ".metadata.json" ) ).max( Comparator.naturalOrder() ).orElseThrow();
    }
    String relation = LakeTables.relation( LakeTables.Format.ICEBERG,
      new String[] { metadata.toString(), LAKE.resolve( "iceberg_warehouse/sales/customers" ).toString() },
      new Variables(), null );
    try ( Connection duckDb = DuckDB.open( null, null ); java.sql.Statement s = duckDb.createStatement();
          java.sql.ResultSet r = s.executeQuery( "SELECT count(*) FROM " + relation ) ) {
      r.next();
      assertEquals( "two tables combined", 1000, r.getLong( 1 ) );
    }
  }

  @Test
  public void notATableIsReportedClearly() throws Exception {
    try {
      LakeTables.relation( LakeTables.Format.DELTA, new String[] { folder.getRoot().toString() }, new Variables(), null );
      fail();
    } catch ( KettleException e ) {
      assertTrue( e.getMessage().contains( "no _delta_log" ) );
    }
    try {
      LakeTables.relation( LakeTables.Format.ICEBERG, new String[] { "s3://bucket/table" }, new Variables(), null );
      fail();
    } catch ( KettleException e ) {
      assertTrue( e.getMessage().contains( "remote location" ) );
    }
  }

  private static void copy( Path from, Path to ) throws Exception {
    try ( Stream<Path> walk = Files.walk( from ) ) {
      for ( Path p : (Iterable<Path>) walk::iterator ) {
        Path target = to.resolve( from.relativize( p ).toString() );
        if ( Files.isDirectory( p ) ) {
          Files.createDirectories( target );
        } else {
          Files.copy( p, target );
        }
      }
    }
  }
}
