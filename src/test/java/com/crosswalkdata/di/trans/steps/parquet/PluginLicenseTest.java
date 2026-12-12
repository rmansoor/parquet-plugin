package com.crosswalkdata.di.trans.steps.parquet;

import com.crosswalkdata.di.trans.steps.parquet.input.DuckDBParquetInput;
import com.crosswalkdata.di.trans.steps.parquet.input.DuckDBParquetInputData;
import com.crosswalkdata.di.trans.steps.parquet.input.DuckDBParquetInputMeta;
import com.crosswalkdata.di.trans.steps.parquet.output.DuckDBParquetOutput;
import com.crosswalkdata.di.trans.steps.parquet.output.DuckDBParquetOutputData;
import com.crosswalkdata.di.trans.steps.parquet.output.DuckDBParquetOutputMeta;
import com.crosswalkdata.di.trans.steps.parquet.util.PluginLicense;
import com.crosswalkdata.di.trans.steps.parquet.util.PluginLicenseTestSupport;
import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.di.core.KettleEnvironment;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.di.trans.step.StepMeta;

import java.io.File;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class PluginLicenseTest {

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  @BeforeClass
  public static void initKettle() throws Exception {
    KettleEnvironment.init( false );
  }

  @After
  public void restore() {
    PluginLicenseTestSupport.reset();
    System.clearProperty( "helix.license.file" );
  }

  private static String denial() {
    try {
      PluginLicense.require( "DuckDB Parquet Output" );
      return null;
    } catch ( KettleException e ) {
      return e.getMessage();
    }
  }

  @Test
  public void allowedEntitlementLetsTheOperationRun() throws Exception {
    PluginLicenseTestSupport.allow();
    PluginLicense.require( "DuckDB Parquet Output" );
  }

  @Test
  public void deniedEntitlementNamesTheStepThePluginAndTheReason() {
    PluginLicenseTestSupport.deny( "This license does not include plugin.duckdb-parquet" );
    String message = denial();
    assertTrue( message, message.contains( "DuckDB Parquet Output cannot run" ) );
    assertTrue( message, message.contains( "plugin.duckdb-parquet" ) );
    assertTrue( message, message.contains( "This license does not include plugin.duckdb-parquet" ) );
    assertTrue( message, message.contains( "refreshed activation" ) );
  }

  @Test
  public void pdiWithoutTheLicensingRuntimeIsRefusedNotAllowed() {
    PluginLicenseTestSupport.missingRuntime();
    String message = denial();
    assertTrue( message, message.contains( "does not include plugin licensing" ) );
  }

  @Test
  public void realRuntimeDeniesWhenNoLicenseIsInstalled() {
    System.setProperty( "helix.license.file", new File( folder.getRoot(), "absent/license" ).getPath() );
    String message = denial();
    assertTrue( "the PR #153 runtime must deny without a license: " + message,
      message != null && message.contains( "DuckDB Parquet Output cannot run" ) );
  }

  @Test
  public void deniedOutputStepFailsBeforeCreatingAnyFile() {
    PluginLicenseTestSupport.deny( "Plugin not purchased" );
    File target = new File( folder.getRoot(), "out/sales" );

    DuckDBParquetOutputMeta meta = new DuckDBParquetOutputMeta();
    meta.setDefault();
    meta.setFilename( target.getPath() );
    TransMeta transMeta = new TransMeta();
    StepMeta stepMeta = new StepMeta( "DuckDB Parquet Output", meta );
    transMeta.addStep( stepMeta );
    DuckDBParquetOutputData data = new DuckDBParquetOutputData();
    DuckDBParquetOutput step = new DuckDBParquetOutput( stepMeta, data, 0, transMeta, new Trans( transMeta ) );

    assertFalse( "a denied step must fail its initialization", step.init( meta, data ) );
    assertEquals( 1, step.getErrors() );
    assertFalse( "no output folder or file may be created", target.getParentFile().exists() );
  }

  @Test
  public void deniedInputStepFailsInitialization() {
    PluginLicenseTestSupport.deny( "Plugin not purchased" );
    DuckDBParquetInputMeta meta = new DuckDBParquetInputMeta();
    meta.setDefault();
    TransMeta transMeta = new TransMeta();
    StepMeta stepMeta = new StepMeta( "DuckDB Parquet Input", meta );
    transMeta.addStep( stepMeta );
    DuckDBParquetInputData data = new DuckDBParquetInputData();
    DuckDBParquetInput step = new DuckDBParquetInput( stepMeta, data, 0, transMeta, new Trans( transMeta ) );

    assertFalse( step.init( meta, data ) );
    assertEquals( 1, step.getErrors() );
  }

  @Test
  public void deniedSqlStepFailsBeforeOpeningDuckDB() {
    PluginLicenseTestSupport.deny( "Plugin not purchased" );
    com.crosswalkdata.di.trans.steps.duckdbsql.DuckDBSqlMeta meta = new com.crosswalkdata.di.trans.steps.duckdbsql.DuckDBSqlMeta();
    meta.setDefault();
    TransMeta transMeta = new TransMeta();
    StepMeta stepMeta = new StepMeta( "DuckDB SQL", meta );
    transMeta.addStep( stepMeta );
    com.crosswalkdata.di.trans.steps.duckdbsql.DuckDBSqlData data = new com.crosswalkdata.di.trans.steps.duckdbsql.DuckDBSqlData();
    com.crosswalkdata.di.trans.steps.duckdbsql.DuckDBSql step =
      new com.crosswalkdata.di.trans.steps.duckdbsql.DuckDBSql( stepMeta, data, 0, transMeta, new Trans( transMeta ) );
    assertFalse( step.init( meta, data ) );
    assertEquals( 1, step.getErrors() );
  }

  @Test
  public void allowedOutputStepInitializes() {
    PluginLicenseTestSupport.allow();
    DuckDBParquetOutputMeta meta = new DuckDBParquetOutputMeta();
    meta.setDefault();
    meta.setFilename( new File( folder.getRoot(), "ok" ).getPath() );
    TransMeta transMeta = new TransMeta();
    StepMeta stepMeta = new StepMeta( "DuckDB Parquet Output", meta );
    transMeta.addStep( stepMeta );
    DuckDBParquetOutputData data = new DuckDBParquetOutputData();
    DuckDBParquetOutput step = new DuckDBParquetOutput( stepMeta, data, 0, transMeta, new Trans( transMeta ) );
    if ( !step.init( meta, data ) ) {
      fail( "an allowed step must initialize" );
    }
  }
}
