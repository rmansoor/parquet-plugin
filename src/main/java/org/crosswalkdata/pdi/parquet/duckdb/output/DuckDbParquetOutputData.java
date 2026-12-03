package org.crosswalkdata.pdi.parquet.duckdb.output;

import org.apache.commons.vfs2.FileObject;
import org.crosswalkdata.pdi.parquet.duckdb.core.ParquetRowWriter;
import org.pentaho.di.trans.step.BaseStepData;
import org.pentaho.di.trans.step.StepDataInterface;

/** Run-time state of one copy of the output step. */
public class DuckDbParquetOutputData extends BaseStepData implements StepDataInterface {
  /** The resolved destination. */
  String filename;
  FileObject target;
  ParquetRowWriter writer;
}
