package com.crosswalkdata.di.trans.steps.parquet.output;

import org.pentaho.di.core.injection.Injection;

/** One column of the output file: the stream field it comes from, its Parquet name and its Parquet type. */
public class DuckDBParquetOutputField implements Cloneable {

  @Injection( name = "FIELD_STREAM_NAME", group = "FIELDS" )
  private String streamField;

  @Injection( name = "FIELD_COLUMN", group = "FIELDS" )
  private String column;

  /** Blank derives the Parquet type from the PDI type. */
  @Injection( name = "FIELD_PARQUET_TYPE", group = "FIELDS" )
  private String parquetType;

  @Injection( name = "FIELD_PRECISION", group = "FIELDS" )
  private String precision;

  @Injection( name = "FIELD_SCALE", group = "FIELDS" )
  private String scale;

  public DuckDBParquetOutputField() {
  }

  public DuckDBParquetOutputField( String streamField, String column, String parquetType ) {
    this.streamField = streamField;
    this.column = column;
    this.parquetType = parquetType;
  }

  public String getStreamField() {
    return streamField;
  }

  public void setStreamField( String streamField ) {
    this.streamField = streamField;
  }

  public String getColumn() {
    return column;
  }

  public void setColumn( String column ) {
    this.column = column;
  }

  /** The Parquet column name; defaults to the stream field name. */
  public String getEffectiveColumn() {
    return column == null || column.trim().isEmpty() ? streamField : column;
  }

  public String getParquetType() {
    return parquetType;
  }

  public void setParquetType( String parquetType ) {
    this.parquetType = parquetType;
  }

  public String getPrecision() {
    return precision;
  }

  public void setPrecision( String precision ) {
    this.precision = precision;
  }

  public String getScale() {
    return scale;
  }

  public void setScale( String scale ) {
    this.scale = scale;
  }

  @Override
  public DuckDBParquetOutputField clone() {
    try {
      return (DuckDBParquetOutputField) super.clone();
    } catch ( CloneNotSupportedException e ) {
      throw new IllegalStateException( e );
    }
  }
}
