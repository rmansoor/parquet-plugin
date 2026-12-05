package com.crosswalkdata.di.trans.steps.duckdbsql;

import com.crosswalkdata.di.trans.steps.parquet.input.DuckDBParquetInputField;
import com.crosswalkdata.di.trans.steps.parquet.util.DuckDB;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetColumn;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowReader;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowWriter;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.di.core.KettleClientEnvironment;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.row.RowMeta;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaBigNumber;
import org.pentaho.di.core.row.value.ValueMetaInteger;
import org.pentaho.di.core.row.value.ValueMetaString;
import org.pentaho.di.core.variables.Variables;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class DuckDBSqlTest {

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  @BeforeClass
  public static void initKettle() throws Exception {
    KettleClientEnvironment.init();
  }

  private static RowMeta salesLayout() {
    RowMeta row = new RowMeta();
    row.addValueMeta( new ValueMetaString( "region" ) );
    row.addValueMeta( new ValueMetaInteger( "units" ) );
    row.addValueMeta( new ValueMetaBigNumber( "amount" ) );
    return row;
  }

  private static DuckDBSqlMeta meta( String sql ) {
    DuckDBSqlMeta meta = new DuckDBSqlMeta();
    meta.setDefault();
    meta.setSql( sql );
    return meta;
  }

  private List<Object[]> run( DuckDBSqlMeta meta, RowMeta layout, Object[][] rows ) throws Exception {
    Variables space = new Variables();
    List<Object[]> out = new ArrayList<>();
    try ( Connection duckDb = DuckDB.open( null, null ) ) {
      if ( layout != null ) {
        try ( ParquetRowWriter table = ParquetRowWriter.loadInto( duckDb, meta.tableName( space ),
          DuckDBSqlMeta.inputColumns( layout, space ) ) ) {
          for ( Object[] r : rows ) {
            table.write( r );
          }
          table.endLoad();
        }
      }
      DuckDBParquetInputField[] fields = meta.effectiveFields( layout, space );
      try ( ParquetRowReader reader = ParquetRowReader.openQuery( duckDb, meta.query( space ),
        DuckDBSqlMeta.readerFields( fields, "sql" ) ) ) {
        Object[] r;
        while ( ( r = reader.next() ) != null ) {
          out.add( r );
        }
      }
    }
    return out;
  }

  @Test
  public void aggregatesIncomingRowsWithExactDecimals() throws Exception {
    DuckDBSqlMeta meta = meta( "SELECT region, sum(units) AS units, sum(amount) AS revenue\n"
      + "FROM input GROUP BY region ORDER BY revenue DESC;" );
    List<Object[]> out = run( meta, salesLayout(), new Object[][] {
      { "EU", 2L, new BigDecimal( "10.10" ) }, { "US", 1L, new BigDecimal( "99.99" ) },
      { "EU", 3L, new BigDecimal( "0.20" ) } } );
    assertEquals( 2, out.size() );
    assertEquals( "US", out.get( 0 )[ 0 ] );
    assertEquals( "EU", out.get( 1 )[ 0 ] );
    assertEquals( 5L, out.get( 1 )[ 1 ] );
    assertEquals( 0, new BigDecimal( "10.30" ).compareTo( (BigDecimal) out.get( 1 )[ 2 ] ) );
  }

  @Test
  public void derivedFieldsFollowTheQueryTypes() throws Exception {
    DuckDBSqlMeta meta = meta( "SELECT region, count(*) AS n, avg(units) AS avg_units, sum(amount) AS total "
      + "FROM input GROUP BY 1" );
    RowMeta row = salesLayout();
    meta.getFields( row, "sql", null, null, new Variables(), null, null );
    assertArrayEquals( new String[] { "region", "n", "avg_units", "total" }, row.getFieldNames() );
    assertEquals( ValueMetaInterface.TYPE_STRING, row.getValueMeta( 0 ).getType() );
    assertEquals( ValueMetaInterface.TYPE_INTEGER, row.getValueMeta( 1 ).getType() );
    assertEquals( ValueMetaInterface.TYPE_NUMBER, row.getValueMeta( 2 ).getType() );
    assertEquals( ValueMetaInterface.TYPE_BIGNUMBER, row.getValueMeta( 3 ).getType() );
  }

  @Test
  public void queriesFilesWithoutIncomingRowsAndJoinsThemToInput() throws Exception {
    Path file = folder.getRoot().toPath().resolve( "targets.parquet" );
    try ( Connection duckDb = DuckDB.open( null, null ); Statement s = duckDb.createStatement() ) {
      s.execute( "COPY (SELECT * FROM (VALUES ('EU', 4), ('US', 10)) t(region, target)) TO '" + file
        + "' (FORMAT PARQUET)" );
    }
    List<Object[]> filesOnly = run( meta( "SELECT count(*) AS n FROM read_parquet('" + file + "')" ), null,
      new Object[0][] );
    assertEquals( 2L, filesOnly.get( 0 )[ 0 ] );

    DuckDBSqlMeta join = meta( "SELECT i.region, sum(i.units) >= max(t.target) AS met FROM input i "
      + "JOIN read_parquet('${DATA}') t USING (region) GROUP BY i.region ORDER BY 1" );
    Variables vars = new Variables();
    vars.setVariable( "DATA", file.toString() );
    join.setSql( vars.environmentSubstitute( join.getSql() ) );
    List<Object[]> out = run( join, salesLayout(), new Object[][] {
      { "EU", 5L, BigDecimal.ONE }, { "US", 1L, BigDecimal.ONE } } );
    assertEquals( true, out.get( 0 )[ 1 ] );
    assertEquals( false, out.get( 1 )[ 1 ] );
  }

  @Test
  public void builderStateIsSavedWithTheStep() throws Exception {
    DuckDBSqlMeta meta = meta( "SELECT 1" );
    meta.setBuilderModel( "<query_builder><distinct>Y</distinct></query_builder>" );
    meta.setBuilderSql( "SELECT 1" );
    DuckDBSqlMeta back = new DuckDBSqlMeta();
    back.loadXML( org.pentaho.di.core.xml.XMLHandler.loadXMLString( "<step>" + meta.getXML() + "</step>", "step" ),
      null, (org.pentaho.metastore.api.IMetaStore) null );
    assertEquals( meta.getBuilderModel(), back.getBuilderModel() );
    assertEquals( "SELECT 1", back.getBuilderSql() );

    DuckDBSqlMeta never = meta( "SELECT 2" );
    assertTrue( "no builder tags until the builder is used", !never.getXML().contains( "builder_" ) );
  }

  @Test
  public void emptyInputStillProducesTheResultShape() throws Exception {
    List<Object[]> out = run( meta( "SELECT count(*) AS n FROM input" ), salesLayout(), new Object[0][] );
    assertEquals( 0L, out.get( 0 )[ 0 ] );
  }

  @Test
  public void invalidSqlIsReportedClearly() {
    try {
      meta( "SELEC nonsense" ).describe( null, new Variables() );
      fail( "invalid SQL" );
    } catch ( KettleException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( "could not be prepared" ) );
    }
  }

  @Test
  public void trailingSemicolonsAreIgnored() {
    assertEquals( "SELECT 1", ParquetColumn.stripTerminator( " SELECT 1 ;; " ) );
  }
}
