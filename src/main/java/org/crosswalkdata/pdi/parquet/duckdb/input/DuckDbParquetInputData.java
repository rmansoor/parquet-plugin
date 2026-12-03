package org.crosswalkdata.pdi.parquet.duckdb.input;

import org.crosswalkdata.pdi.parquet.duckdb.core.ParquetRowReader;
import org.crosswalkdata.pdi.parquet.duckdb.core.ParquetSources;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.trans.step.BaseStepData;
import org.pentaho.di.trans.step.StepDataInterface;

import java.sql.Connection;

/** Run-time state of one copy of the input step. */
public class DuckDbParquetInputData extends BaseStepData implements StepDataInterface {
  Connection duckDb;
  ParquetSources sources;
  ParquetRowReader reader;
  RowMetaInterface outputRowMeta;
}
