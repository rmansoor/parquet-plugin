package com.crosswalkdata.di.trans.steps.parquet;

import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowWriter;
import com.crosswalkdata.di.trans.steps.parquet.input.DuckDBParquetInputField;
import com.crosswalkdata.di.trans.steps.parquet.input.DuckDBParquetInputMeta;
import com.crosswalkdata.di.trans.steps.parquet.output.DuckDBParquetOutputField;
import com.crosswalkdata.di.trans.steps.parquet.output.DuckDBParquetOutputMeta;
import org.junit.BeforeClass;
import org.junit.Test;
import org.pentaho.di.core.KettleClientEnvironment;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.row.RowMeta;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaBigNumber;
import org.pentaho.di.core.row.value.ValueMetaDate;
import org.pentaho.di.core.row.value.ValueMetaString;
import org.pentaho.di.core.variables.Variables;
import org.pentaho.di.core.xml.XMLHandler;
import org.w3c.dom.Node;

import java.util.Calendar;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class StepMetaTest {

  @BeforeClass
  public static void initKettle() throws Exception {
    KettleClientEnvironment.init();
  }

  private static Node step( String xml ) throws Exception {
    return XMLHandler.getSubNode( XMLHandler.loadXMLString( "<step>" + xml + "</step>" ), "step" );
  }

  @Test
  public void inputSettingsSurviveXml() throws Exception {
    DuckDBParquetInputMeta meta = new DuckDBParquetInputMeta();
    meta.setDefault();
    meta.setFileNames( new String[] { "${DATA}/sales", "/tmp/a&b/*.parquet" } );
    DuckDBParquetInputField amount = new DuckDBParquetInputField( "amount", "Amount", ValueMetaInterface.TYPE_BIGNUMBER );
    amount.setLength( 18 );
    amount.setPrecision( 2 );
    DuckDBParquetInputField day = new DuckDBParquetInputField( "day", null, ValueMetaInterface.TYPE_DATE );
    day.setFormat( "yyyy-MM-dd" );
    meta.setFields( new DuckDBParquetInputField[] { amount, day } );
    meta.setUnionByName( false );
    meta.setHivePartitioning( true );
    meta.setIncludeFilename( true );
    meta.setFilenameField( "source" );
    meta.setRowLimit( "100" );

    DuckDBParquetInputMeta loaded = new DuckDBParquetInputMeta();
    loaded.loadXML( step( meta.getXML() ), null, (org.pentaho.metastore.api.IMetaStore) null );

    assertArrayEquals( meta.getFileNames(), loaded.getFileNames() );
    assertFalse( loaded.isUnionByName() );
    assertTrue( loaded.isHivePartitioning() );
    assertTrue( loaded.isIncludeFilename() );
    assertEquals( "source", loaded.getFilenameField() );
    assertEquals( "100", loaded.getRowLimit() );
    assertEquals( 2, loaded.getFields().length );
    assertEquals( ValueMetaInterface.TYPE_BIGNUMBER, loaded.getFields()[ 0 ].getType() );
    assertEquals( 18, loaded.getFields()[ 0 ].getLength() );
    assertEquals( 2, loaded.getFields()[ 0 ].getPrecision() );
    assertEquals( "yyyy-MM-dd", loaded.getFields()[ 1 ].getFormat() );

    RowMeta row = new RowMeta();
    row.addValueMeta( new ValueMetaString( "incoming" ) );
    loaded.getFields( row, "step", null, null, new Variables(), null, null );
    assertArrayEquals( "input fields replace the incoming stream", new String[] { "Amount", "day", "source" },
      row.getFieldNames() );
  }

  @Test
  public void olderStepXmlDefaultsToUnionByName() throws Exception {
    DuckDBParquetInputMeta loaded = new DuckDBParquetInputMeta();
    loaded.loadXML( step( "<files/><fields/>" ), null, (org.pentaho.metastore.api.IMetaStore) null );
    assertTrue( loaded.isUnionByName() );
  }

  @Test
  public void outputSettingsSurviveXml() throws Exception {
    DuckDBParquetOutputMeta meta = new DuckDBParquetOutputMeta();
    meta.setDefault();
    meta.setFilename( "/out/sales" );
    meta.setOverwrite( true );
    meta.setCompression( "ZSTD" );
    meta.setRowGroupSize( "50000" );
    meta.setFields( new DuckDBParquetOutputField[] { new DuckDBParquetOutputField( "amt", "amount", "DECIMAL" ) } );
    meta.getFields()[ 0 ].setPrecision( "12" );
    meta.getFields()[ 0 ].setScale( "2" );

    DuckDBParquetOutputMeta loaded = new DuckDBParquetOutputMeta();
    loaded.loadXML( step( meta.getXML() ), null, (org.pentaho.metastore.api.IMetaStore) null );

    assertEquals( "/out/sales", loaded.getFilename() );
    assertTrue( loaded.isOverwrite() );
    assertTrue( loaded.isCreateParentFolder() );
    assertEquals( "ZSTD", loaded.getCompression() );
    assertEquals( "50000", loaded.getRowGroupSize() );
    assertEquals( "amount", loaded.getFields()[ 0 ].getColumn() );
    assertEquals( "12", loaded.getFields()[ 0 ].getPrecision() );
  }

  @Test
  public void outputFileNameGetsStampsCopyAndExtension() {
    DuckDBParquetOutputMeta meta = new DuckDBParquetOutputMeta();
    meta.setDefault();
    Variables vars = new Variables();
    vars.setVariable( "OUT", "/data" );
    meta.setFilename( "${OUT}/sales" );
    Calendar when = Calendar.getInstance();
    when.set( 2026, Calendar.DECEMBER, 3, 14, 5, 9 );

    assertEquals( "/data/sales.parquet", meta.buildFilename( vars, when.getTime() ) );
    meta.setIncludeDate( true );
    meta.setIncludeTime( true );
    assertEquals( "/data/sales_20261203_140509_2.parquet", meta.buildFilename( vars, when.getTime(), 2 ) );
    meta.setSpecifyDateFormat( true );
    meta.setDateFormat( "yyyy-MM" );
    assertEquals( "/data/sales_2026-12.parquet", meta.buildFilename( vars, when.getTime() ) );
    meta.setFilename( "/data/already.parquet" );
    meta.setSpecifyDateFormat( false );
    meta.setIncludeDate( false );
    meta.setIncludeTime( false );
    assertEquals( "/data/already.parquet", meta.buildFilename( vars, when.getTime() ) );
  }

  @Test
  public void outputColumnsDefaultToEveryFieldAndValidateConfiguredOnes() throws Exception {
    RowMeta stream = new RowMeta();
    ValueMetaBigNumber amount = new ValueMetaBigNumber( "amount" );
    amount.setLength( 12, 3 );
    stream.addValueMeta( amount );
    stream.addValueMeta( new ValueMetaDate( "when" ) );

    DuckDBParquetOutputMeta meta = new DuckDBParquetOutputMeta();
    meta.setDefault();
    List<ParquetRowWriter.Column> all = meta.columns( stream, new Variables() );
    assertEquals( 2, all.size() );

    meta.setFields( new DuckDBParquetOutputField[] { new DuckDBParquetOutputField( "missing", null, null ) } );
    try {
      meta.columns( stream, new Variables() );
      fail( "unknown stream field" );
    } catch ( KettleException expected ) {
      assertTrue( expected.getMessage().contains( "'missing' is not in the incoming stream" ) );
    }
    meta.setFields( new DuckDBParquetOutputField[] { new DuckDBParquetOutputField( "amount", null, "MONEY" ) } );
    try {
      meta.columns( stream, new Variables() );
      fail( "unsupported type" );
    } catch ( KettleException expected ) {
      assertTrue( expected.getMessage().contains( "'MONEY'" ) );
    }
  }

  @Test
  public void compressionIsValidated() {
    DuckDBParquetOutputMeta meta = new DuckDBParquetOutputMeta();
    meta.setDefault();
    meta.setCompression( "zstd" );
    assertEquals( "ZSTD", meta.compressionCodec( new Variables() ) );
    meta.setCompression( "none" );
    assertEquals( "UNCOMPRESSED", meta.compressionCodec( new Variables() ) );
    meta.setCompression( "lzo" );
    try {
      meta.compressionCodec( new Variables() );
      fail( "lzo is not supported by DuckDB" );
    } catch ( IllegalArgumentException expected ) {
      assertTrue( expected.getMessage().contains( "lzo" ) );
    }
  }
}
