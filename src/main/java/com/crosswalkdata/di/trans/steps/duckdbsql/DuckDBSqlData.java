package com.crosswalkdata.di.trans.steps.duckdbsql;

import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowReader;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowWriter;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.trans.step.BaseStepData;
import org.pentaho.di.trans.step.StepDataInterface;

import java.nio.file.Path;
import java.sql.Connection;

/** Run-time state of one copy of the DuckDB SQL step. */
public class DuckDBSqlData extends BaseStepData implements StepDataInterface {
  Path tempDirectory;
  Connection duckDb;
  boolean hasInput;
  RowMetaInterface inputRowMeta;
  ParquetRowWriter table;
  ParquetRowReader reader;
  RowMetaInterface outputRowMeta;
}
