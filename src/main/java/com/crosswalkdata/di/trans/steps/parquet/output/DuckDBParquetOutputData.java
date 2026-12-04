package com.crosswalkdata.di.trans.steps.parquet.output;

import org.apache.commons.vfs2.FileObject;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowWriter;
import org.pentaho.di.trans.step.BaseStepData;
import org.pentaho.di.trans.step.StepDataInterface;

/** Run-time state of one copy of the output step. */
public class DuckDBParquetOutputData extends BaseStepData implements StepDataInterface {
  /** The resolved destination. */
  String filename;
  FileObject target;
  ParquetRowWriter writer;
}
