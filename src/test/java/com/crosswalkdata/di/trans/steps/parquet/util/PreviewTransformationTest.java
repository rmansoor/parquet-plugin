package com.crosswalkdata.di.trans.steps.parquet.util;

import com.crosswalkdata.di.trans.steps.duckdbsql.DuckDBSqlMeta;
import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;
import org.pentaho.di.core.KettleEnvironment;
import org.pentaho.di.core.annotations.Step;
import org.pentaho.di.core.plugins.StepPluginType;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.trans.TransHopMeta;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.di.trans.step.RowAdapter;
import org.pentaho.di.trans.step.StepMeta;
import org.pentaho.di.trans.steps.dummytrans.DummyTransMeta;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * CWDI-162 end to end: a DuckDB SQL step reading 100,000 rows, in a real transformation (Spoon's preview path sets
 * Trans.setPreview). Not licensed: the preview gets 100 rows and ends cleanly; a real run fails. Licensed: all rows.
 */
public class PreviewTransformationTest {

  @BeforeClass
  public static void init() throws Exception {
    KettleEnvironment.init( false );
    StepPluginType.getInstance().handlePluginAnnotation( DuckDBSqlMeta.class,
      DuckDBSqlMeta.class.getAnnotation( Step.class ), new ArrayList<>(), true, null );
  }

  @After
  public void restore() {
    PluginLicenseTestSupport.reset();
  }

  /** Runs SQL → Dummy and returns the rows the SQL step sent, or -1 when the transformation failed. */
  private static int run( boolean preview ) throws Exception {
    DuckDBSqlMeta sql = new DuckDBSqlMeta();
    sql.setDefault();
    sql.setSql( "SELECT range AS n FROM range(100000)" );
    TransMeta transMeta = new TransMeta();
    StepMeta step = new StepMeta( "sql", sql );
    StepMeta sink = new StepMeta( "sink", new DummyTransMeta() );
    transMeta.addStep( step );
    transMeta.addStep( sink );
    transMeta.addTransHop( new TransHopMeta( step, sink ) );
    Trans trans = new Trans( transMeta );
    trans.setPreview( preview );
    try {
      trans.prepareExecution( null );
    } catch ( org.pentaho.di.core.exception.KettleException initFailed ) {
      return -1; // a step refused at init
    }
    AtomicInteger rows = new AtomicInteger();
    trans.findRunThread( "sql" ).addRowListener( new RowAdapter() {
      @Override
      public void rowWrittenEvent( RowMetaInterface rowMeta, Object[] row ) {
        rows.incrementAndGet();
      }
    } );
    trans.startThreads();
    trans.waitUntilFinished();
    return trans.getErrors() > 0 ? -1 : rows.get();
  }

  @Test( timeout = 60000 )
  public void notLicensedPreviewGets100RowsAndFinishes() throws Exception {
    PluginLicenseTestSupport.deny( "Plugin not purchased" );
    assertEquals( PluginLicense.PREVIEW_ROWS, run( true ) );
  }

  @Test( timeout = 60000 )
  public void notLicensedRealRunFails() throws Exception {
    PluginLicenseTestSupport.deny( "Plugin not purchased" );
    assertEquals( -1, run( false ) );
  }

  @Test( timeout = 60000 )
  public void licensedRunSendsEveryRow() throws Exception {
    PluginLicenseTestSupport.allow();
    int n = run( false );
    assertTrue( String.valueOf( n ), n == 100000 );
  }
}
