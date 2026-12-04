package com.crosswalkdata.di.trans.steps.parquet.input;

import org.pentaho.di.core.injection.Injection;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaFactory;

/** One output field of the input step: a Parquet column and the PDI value it becomes. */
public class DuckDBParquetInputField implements Cloneable {

  @Injection( name = "FIELD_COLUMN", group = "FIELDS" )
  private String column;

  @Injection( name = "FIELD_NAME", group = "FIELDS" )
  private String name;

  private int type = ValueMetaInterface.TYPE_STRING;

  @Injection( name = "FIELD_FORMAT", group = "FIELDS" )
  private String format;

  @Injection( name = "FIELD_LENGTH", group = "FIELDS" )
  private int length = -1;

  @Injection( name = "FIELD_PRECISION", group = "FIELDS" )
  private int precision = -1;

  public DuckDBParquetInputField() {
  }

  public DuckDBParquetInputField( String column, String name, int type ) {
    this.column = column;
    this.name = name;
    this.type = type;
  }

  public String getColumn() {
    return column;
  }

  public void setColumn( String column ) {
    this.column = column;
  }

  public String getName() {
    return name;
  }

  public void setName( String name ) {
    this.name = name;
  }

  /** The PDI field name; defaults to the column name. */
  public String getEffectiveName() {
    return name == null || name.trim().isEmpty() ? column : name;
  }

  public int getType() {
    return type;
  }

  public void setType( int type ) {
    this.type = type;
  }

  public String getTypeDesc() {
    return ValueMetaFactory.getValueMetaName( type );
  }

  @Injection( name = "FIELD_TYPE", group = "FIELDS" )
  public void setTypeDesc( String typeDesc ) {
    int id = ValueMetaFactory.getIdForValueMeta( typeDesc );
    this.type = id == ValueMetaInterface.TYPE_NONE ? ValueMetaInterface.TYPE_STRING : id;
  }

  public String getFormat() {
    return format;
  }

  public void setFormat( String format ) {
    this.format = format;
  }

  public int getLength() {
    return length;
  }

  public void setLength( int length ) {
    this.length = length;
  }

  public int getPrecision() {
    return precision;
  }

  public void setPrecision( int precision ) {
    this.precision = precision;
  }

  @Override
  public DuckDBParquetInputField clone() {
    try {
      return (DuckDBParquetInputField) super.clone();
    } catch ( CloneNotSupportedException e ) {
      throw new IllegalStateException( e );
    }
  }
}
