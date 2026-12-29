package com.crosswalkdata.di.trans.steps.parquet.input;

import com.crosswalkdata.di.trans.steps.parquet.util.PreviewCap;
import com.crosswalkdata.di.trans.steps.parquet.util.DuckDB;
import com.crosswalkdata.di.trans.steps.parquet.util.LakeTables;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowReader;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetSources;
import com.crosswalkdata.di.trans.steps.parquet.util.PluginLicense;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.row.RowDataUtil;
import org.pentaho.di.core.row.RowMeta;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.di.trans.step.BaseStep;
import org.pentaho.di.trans.step.StepDataInterface;
import org.pentaho.di.trans.step.StepInterface;
import org.pentaho.di.trans.step.StepMeta;
import org.pentaho.di.trans.step.StepMetaInterface;

import java.sql.SQLException;

/** Reads Parquet files with an embedded DuckDB engine and emits one PDI row per Parquet row. */
public class DuckDBParquetInput extends BaseStep implements StepInterface {

  /** The license allowance for this execution (CWDI-162). */
  private PreviewCap previewCap = PreviewCap.NONE;

  private DuckDBParquetInputMeta meta;
  private DuckDBParquetInputData data;

  public DuckDBParquetInput( StepMeta stepMeta, StepDataInterface stepDataInterface, int copyNr,
                             TransMeta transMeta, Trans trans ) {
    super( stepMeta, stepDataInterface, copyNr, transMeta, trans );
  }

  @Override
  public boolean init( StepMetaInterface smi, StepDataInterface sdi ) {
    meta = (DuckDBParquetInputMeta) smi;
    data = (DuckDBParquetInputData) sdi;
    // License gate first: no DuckDB engine, file access or other side effect happens before it allows the run.
    try {
      previewCap = PreviewCap.start( this );
    } catch ( KettleException denied ) {
      logError( denied.getMessage() );
      setErrors( 1 );
      return false;
    }
    return super.init( smi, sdi );
  }

  @Override
  public boolean processRow( StepMetaInterface smi, StepDataInterface sdi ) throws KettleException {
    if ( previewCap.reached() ) {
      setOutputDone(); // an input step: stop reading files once the capped preview has its rows
      return false;
    }
    if ( first ) {
      first = false;
      if ( !open() ) {
        setOutputDone();
        return false;
      }
    }
    Object[] values = data.reader.next();
    if ( values == null || isStopped() ) {
      setOutputDone();
      return false;
    }
    Object[] row = RowDataUtil.allocateRowData( data.outputRowMeta.size() );
    System.arraycopy( values, 0, row, 0, values.length );
    incrementLinesInput();
    putRow( data.outputRowMeta, row );
    if ( checkFeedback( getLinesInput() ) && log.isBasic() ) {
      logBasic( "Read " + getLinesInput() + " Parquet rows" );
    }
    return true;
  }

  /** Opens DuckDB and the files. Returns false when there is nothing to read and that is allowed. */
  private boolean open() throws KettleException {
    data.outputRowMeta = new RowMeta();
    meta.getFields( data.outputRowMeta, getStepname(), null, null, this, repository, metaStore );
    try {
      data.duckDb = DuckDB.open( null, environmentSubstitute( meta.getMemoryLimit() ) );
    } catch ( SQLException e ) {
      throw new KettleException( "Unable to start the embedded DuckDB engine: " + e.getMessage(), e );
    }
    LakeTables.Format format = LakeTables.format( environmentSubstitute( meta.getTableFormat() ) );
    if ( format == null ) {
      throw new KettleException( "Unknown table format '" + meta.getTableFormat() + "'; use PARQUET, DELTA or ICEBERG" );
    }
    if ( format != LakeTables.Format.PARQUET ) {
      long tableLimit = Const.toLong( environmentSubstitute( meta.getRowLimit() ), 0L );
      String relation = LakeTables.relation( format, meta.getFileNames(), this, log );
      try {
        data.reader = ParquetRowReader.openTable( data.duckDb, relation, meta.readerFields( getStepname() ), tableLimit );
      } catch ( KettleException e ) {
        throw LakeTables.explain( format, e );
      }
      return true;
    }
    data.sources = ParquetSources.resolve( meta.getFileNames(), this, data.duckDb, meta.isAllowMissingFiles(), log );
    if ( data.sources.isEmpty() ) {
      if ( meta.isAllowMissingFiles() ) {
        logBasic( "No Parquet files to read" );
        return false;
      }
      throw new KettleException( "No Parquet input files are configured" );
    }
    if ( log.isDetailed() ) {
      logDetailed( "Reading Parquet from " + String.join( ", ", data.sources.paths() ) );
    }
    long limit = Const.toLong( environmentSubstitute( meta.getRowLimit() ), 0L );
    data.reader = ParquetRowReader.open( data.duckDb, data.sources, meta.readerFields( getStepname() ),
      meta.isUnionByName(), meta.isHivePartitioning(), meta.isIncludeFilename(), limit );
    return true;
  }

  @Override
  public void dispose( StepMetaInterface smi, StepDataInterface sdi ) {
    data = (DuckDBParquetInputData) sdi;
    if ( data.reader != null ) {
      data.reader.close();
      data.reader = null;
    }
    if ( data.duckDb != null ) {
      try {
        data.duckDb.close();
      } catch ( SQLException e ) {
        logError( "Unable to close the embedded DuckDB engine", e );
      }
      data.duckDb = null;
    }
    if ( data.sources != null ) {
      data.sources.close();
      data.sources = null;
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
