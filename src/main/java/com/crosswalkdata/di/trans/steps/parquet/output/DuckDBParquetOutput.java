package com.crosswalkdata.di.trans.steps.parquet.output;

import org.apache.commons.vfs2.FileObject;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowWriter;
import com.crosswalkdata.di.trans.steps.parquet.util.PluginLicense;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.ResultFile;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.vfs.KettleVFS;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.di.trans.step.BaseStep;
import org.pentaho.di.trans.step.StepDataInterface;
import org.pentaho.di.trans.step.StepInterface;
import org.pentaho.di.trans.step.StepMeta;
import org.pentaho.di.trans.step.StepMetaInterface;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URISyntaxException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Date;
import java.util.UUID;

/**
 * Writes the incoming rows to one Parquet file through an embedded DuckDB engine and passes the rows on unchanged.
 *
 * <p>The file is written next to its destination under a temporary name and moved into place when complete, so a
 * failed run never leaves a truncated Parquet file behind. Destinations on other PDI VFS file systems are written
 * locally first and then copied through PDI's VFS.</p>
 */
public class DuckDBParquetOutput extends BaseStep implements StepInterface {

  private DuckDBParquetOutputMeta meta;
  private DuckDBParquetOutputData data;

  public DuckDBParquetOutput( StepMeta stepMeta, StepDataInterface stepDataInterface, int copyNr,
                              TransMeta transMeta, Trans trans ) {
    super( stepMeta, stepDataInterface, copyNr, transMeta, trans );
  }

  @Override
  public boolean init( StepMetaInterface smi, StepDataInterface sdi ) {
    meta = (DuckDBParquetOutputMeta) smi;
    data = (DuckDBParquetOutputData) sdi;
    // License gate first: no DuckDB engine, file access or other side effect happens before it allows the run.
    try {
      // Writes files / captures changes: a preview without a license is refused, never capped (CWDI-163).
      PluginLicense.forStep( this, false );
    } catch ( KettleException denied ) {
      logError( denied.getMessage() );
      setErrors( 1 );
      return false;
    }
    if ( !super.init( smi, sdi ) ) {
      return false;
    }
    try {
      meta.compressionCodec( this );
      int copy = getStepMeta().getCopies() > 1 ? getCopy() : -1;
      data.filename = meta.buildFilename( this, new Date(), copy );
      if ( Const.isEmpty( data.filename ) ) {
        logError( "No output file name is configured" );
        return false;
      }
      data.target = KettleVFS.getFileObject( data.filename, this );
      if ( data.target.exists() && !meta.isOverwrite() ) {
        logError( "The output file " + data.filename + " already exists and overwriting is not enabled" );
        return false;
      }
      return true;
    } catch ( Exception e ) {
      logError( "Unable to prepare the Parquet output: " + e.getMessage(), e );
      return false;
    }
  }

  @Override
  public boolean processRow( StepMetaInterface smi, StepDataInterface sdi ) throws KettleException {
    Object[] row = getRow();
    if ( row == null ) {
      finish();
      setOutputDone();
      return false;
    }
    if ( first ) {
      first = false;
      data.writer = ParquetRowWriter.open( meta.columns( getInputRowMeta(), this ),
        environmentSubstitute( meta.getMemoryLimit() ) );
    }
    data.writer.write( row );
    incrementLinesOutput();
    putRow( getInputRowMeta(), row );
    if ( checkFeedback( getLinesOutput() ) && log.isBasic() ) {
      logBasic( "Buffered " + getLinesOutput() + " rows for " + data.filename );
    }
    return true;
  }

  private void finish() throws KettleException {
    if ( data.writer == null ) {
      // No rows arrived: write an empty file with the expected schema so downstream readers still find it.
      RowMetaInterface layout = getTransMeta().getPrevStepFields( getStepMeta() );
      if ( layout == null || layout.isEmpty() ) {
        logBasic( "No rows and no known field layout; " + data.filename + " was not written" );
        return;
      }
      data.writer = ParquetRowWriter.open( meta.columns( layout, this ),
        environmentSubstitute( meta.getMemoryLimit() ) );
    }
    long rowGroupSize = Const.toLong( environmentSubstitute( meta.getRowGroupSize() ), 0L );
    String compression = meta.compressionCodec( this );
    try {
      if ( "file".equals( data.target.getName().getScheme() ) ) {
        writeLocal( Paths.get( data.target.getURL().toURI() ), compression, rowGroupSize );
      } else {
        writeRemote( compression, rowGroupSize );
      }
    } catch ( IOException | URISyntaxException e ) {
      throw new KettleException( "Unable to write " + data.filename + ": " + e.getMessage(), e );
    }
    logBasic( "Wrote " + data.writer.getRowCount() + " rows to " + data.filename );
    if ( meta.isAddToResult() ) {
      addResultFile( new ResultFile( ResultFile.FILE_TYPE_GENERAL, data.target, getTransMeta().getName(),
        getStepname() ) );
    }
  }

  private void writeLocal( Path destination, String compression, long rowGroupSize )
    throws IOException, KettleException {
    Path folder = destination.toAbsolutePath().getParent();
    if ( !Files.isDirectory( folder ) ) {
      if ( !meta.isCreateParentFolder() ) {
        throw new KettleException( "The output folder " + folder + " does not exist" );
      }
      Files.createDirectories( folder );
    }
    Path partial = folder.resolve( "." + destination.getFileName() + "." + UUID.randomUUID() + ".tmp" );
    try {
      data.writer.finish( partial, compression, rowGroupSize );
      if ( Files.exists( destination ) && !meta.isOverwrite() ) {
        throw new KettleException( "The output file " + destination + " was created by someone else while writing" );
      }
      try {
        Files.move( partial, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE );
      } catch ( AtomicMoveNotSupportedException e ) {
        Files.move( partial, destination, StandardCopyOption.REPLACE_EXISTING );
      }
    } finally {
      Files.deleteIfExists( partial );
    }
  }

  private void writeRemote( String compression, long rowGroupSize ) throws IOException, KettleException {
    Path partial = Files.createTempFile( "parquet-plugin-", ".parquet" );
    Files.delete( partial ); // DuckDB creates the file itself
    try {
      data.writer.finish( partial, compression, rowGroupSize );
      FileObject parent = data.target.getParent();
      if ( parent != null && !parent.exists() ) {
        if ( !meta.isCreateParentFolder() ) {
          throw new KettleException( "The output folder " + parent.getName().getFriendlyURI() + " does not exist" );
        }
        parent.createFolder();
      }
      try ( OutputStream out = data.target.getContent().getOutputStream() ) {
        Files.copy( partial, out );
      }
    } finally {
      Files.deleteIfExists( partial );
    }
  }

  @Override
  public void dispose( StepMetaInterface smi, StepDataInterface sdi ) {
    data = (DuckDBParquetOutputData) sdi;
    if ( data.writer != null ) {
      data.writer.close();
      data.writer = null;
    }
    super.dispose( smi, sdi );
  }
}
