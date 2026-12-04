package com.crosswalkdata.di.trans.steps.parquet.input;

import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowReader;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetSources;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.trans.step.BaseStepData;
import org.pentaho.di.trans.step.StepDataInterface;

import java.sql.Connection;

/** Run-time state of one copy of the input step. */
public class DuckDBParquetInputData extends BaseStepData implements StepDataInterface {
  Connection duckDb;
  ParquetSources sources;
  ParquetRowReader reader;
  RowMetaInterface outputRowMeta;
}
