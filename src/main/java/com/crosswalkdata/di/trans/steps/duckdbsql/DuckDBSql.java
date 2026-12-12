package com.crosswalkdata.di.trans.steps.duckdbsql;

import com.crosswalkdata.di.trans.steps.parquet.util.PreviewCap;
import com.crosswalkdata.di.trans.steps.parquet.input.DuckDBParquetInputField;
import com.crosswalkdata.di.trans.steps.parquet.util.DuckDB;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowReader;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowWriter;
import com.crosswalkdata.di.trans.steps.parquet.util.PluginLicense;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.row.RowDataUtil;
import org.pentaho.di.core.row.RowMeta;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.di.trans.step.BaseStep;
import org.pentaho.di.trans.step.StepDataInterface;
import org.pentaho.di.trans.step.StepInterface;
import org.pentaho.di.trans.step.StepMeta;
import org.pentaho.di.trans.step.StepMetaInterface;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * Loads the incoming rows (if any) into a DuckDB table, runs the configured SQL query and emits its result. Without
 * an incoming hop the step is an input step (for example SQL over Parquet, CSV or JSON files).
 */
public class DuckDBSql extends BaseStep implements StepInterface {

  /** The license allowance for this execution (CWDI-162). */
  private PreviewCap previewCap = PreviewCap.NONE;

  private DuckDBSqlMeta meta;
  private DuckDBSqlData data;

  public DuckDBSql( StepMeta stepMeta, StepDataInterface sdi, int copyNr, TransMeta transMeta, Trans trans ) {
    super( stepMeta, sdi, copyNr, transMeta, trans );
  }

  @Override
  public boolean init( StepMetaInterface smi, StepDataInterface sdi ) {
    meta = (DuckDBSqlMeta) smi;
    data = (DuckDBSqlData) sdi;
    // License gate first: no DuckDB engine, file access or other side effect happens before it allows the run.
    try {
      previewCap = PreviewCap.start( this );
    } catch ( KettleException denied ) {
      logError( denied.getMessage() );
      setErrors( 1 );
      return false;
    }
    if ( !super.init( smi, sdi ) ) {
      return false;
    }
    try {
      data.tempDirectory = Files.createTempDirectory( "pdi-duckdb-sql-" );
      data.duckDb = DuckDB.open( data.tempDirectory, environmentSubstitute( meta.getMemoryLimit() ) );
      data.hasInput = getTransMeta().findNrPrevSteps( getStepMeta() ) > 0;
      return true;
    } catch ( IOException | SQLException e ) {
      logError( "Unable to start the embedded DuckDB engine: " + e.getMessage(), e );
      return false;
    }
  }

  @Override
  public boolean processRow( StepMetaInterface smi, StepDataInterface sdi ) throws KettleException {
    if ( previewCap.reached() && data.reader != null ) {
      setOutputDone(); // input fully loaded; the capped preview has its rows
      return false;
    }
    if ( data.reader == null ) {
      if ( data.hasInput && !load() ) {
        return true; // more incoming rows to load
      }
      startQuery();
    }
    Object[] values = data.reader.next();
    if ( values == null || isStopped() ) {
      setOutputDone();
      return false;
    }
    Object[] row = RowDataUtil.allocateRowData( data.outputRowMeta.size() );
    System.arraycopy( values, 0, row, 0, values.length );
    putRow( data.outputRowMeta, row );
    return true;
  }

  /** Appends one incoming row; returns true once the input has ended and the table is complete. */
  private boolean load() throws KettleException {
    Object[] row = getRow();
    if ( data.table == null ) {
      RowMetaInterface layout = row != null ? getInputRowMeta() : getTransMeta().getPrevStepFields( getStepMeta() );
      data.inputRowMeta = layout == null ? new RowMeta() : layout.clone();
      data.table = ParquetRowWriter.loadInto( data.duckDb, meta.tableName( this ),
        DuckDBSqlMeta.inputColumns( data.inputRowMeta, this ) );
    }
    if ( row != null ) {
      data.table.write( row );
      if ( checkFeedback( getLinesRead() ) && log.isBasic() ) {
        logBasic( "Loaded " + getLinesRead() + " rows into table " + meta.tableName( this ) );
      }
      return false;
    }
    data.table.endLoad();
    logBasic( "Loaded " + data.table.getRowCount() + " rows into table " + meta.tableName( this ) );
    return true;
  }

  private void startQuery() throws KettleException {
    DuckDBParquetInputField[] fields = meta.effectiveFields( data.inputRowMeta, this );
    data.outputRowMeta = new RowMeta();
    for ( DuckDBParquetInputField f : fields ) {
      data.outputRowMeta.addValueMeta( DuckDBSqlMeta.fieldMeta( f, getStepname() ) );
    }
    if ( log.isDetailed() ) {
      logDetailed( "Running SQL:\n" + meta.query( this ) );
    }
    data.reader = ParquetRowReader.openQuery( data.duckDb, meta.query( this ),
      DuckDBSqlMeta.readerFields( fields, getStepname() ) );
  }

  @Override
  public void dispose( StepMetaInterface smi, StepDataInterface sdi ) {
    data = (DuckDBSqlData) sdi;
    if ( data.reader != null ) {
      data.reader.close();
    }
    if ( data.table != null ) {
      data.table.close();
    }
    if ( data.duckDb != null ) {
      try {
        data.duckDb.close();
      } catch ( SQLException e ) {
        logError( "Unable to close the embedded DuckDB engine", e );
      }
    }
    if ( data.tempDirectory != null ) {
      try ( Stream<Path> walk = Files.walk( data.tempDirectory ) ) {
        walk.sorted( Comparator.reverseOrder() ).forEach( p -> p.toFile().delete() );
      } catch ( IOException ignored ) {
        // best effort; lives under java.io.tmpdir
      }
    }
    super.dispose( smi, sdi );
  }

  /** Not-licensed preview (CWDI-162): at most PluginLicense.PREVIEW_ROWS rows leave this step. */
  @Override
  public void putRow( org.pentaho.di.core.row.RowMetaInterface rowMeta, Object[] row )
    throws org.pentaho.di.core.exception.KettleStepException {
    if ( previewCap.admit() ) {
      super.putRow( rowMeta, row );
    }
  }
}
