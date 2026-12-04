package com.crosswalkdata.di.trans.steps.parquet.input;

import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowReader;
import org.pentaho.di.core.CheckResult;
import org.pentaho.di.core.CheckResultInterface;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.annotations.Step;
import org.pentaho.di.core.database.DatabaseMeta;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.exception.KettlePluginException;
import org.pentaho.di.core.exception.KettleStepException;
import org.pentaho.di.core.exception.KettleXMLException;
import org.pentaho.di.core.injection.Injection;
import org.pentaho.di.core.injection.InjectionDeep;
import org.pentaho.di.core.injection.InjectionSupported;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaFactory;
import org.pentaho.di.core.row.value.ValueMetaString;
import org.pentaho.di.core.variables.VariableSpace;
import org.pentaho.di.core.xml.XMLHandler;
import org.pentaho.di.i18n.BaseMessages;
import org.pentaho.di.repository.ObjectId;
import org.pentaho.di.repository.Repository;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.di.trans.step.BaseStepMeta;
import org.pentaho.di.trans.step.StepDataInterface;
import org.pentaho.di.trans.step.StepInterface;
import org.pentaho.di.trans.step.StepMeta;
import org.pentaho.di.trans.step.StepMetaInterface;
import org.pentaho.metastore.api.IMetaStore;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.List;

/** Settings of the "DuckDB Parquet Input" step. */
@Step(
  id = "DuckDBParquetInput",
  name = "DuckDBParquetInput.Name",
  description = "DuckDBParquetInput.Description",
  image = "com/crosswalkdata/di/trans/steps/parquet/input/parquet-input.svg",
  categoryDescription = "i18n:org.pentaho.di.trans.step:BaseStep.Category.Input",
  i18nPackageName = "com.crosswalkdata.di.trans.steps.parquet.input",
  documentationUrl = "DuckDBParquetInput.DocumentationURL" )
@InjectionSupported( localizationPrefix = "DuckDBParquetInput.Injection.", groups = { "FILES", "FIELDS" } )
public class DuckDBParquetInputMeta extends BaseStepMeta implements StepMetaInterface {

  private static final Class<?> PKG = DuckDBParquetInputMeta.class;

  @Injection( name = "FILE_NAME", group = "FILES" )
  private String[] fileNames = new String[ 0 ];

  @InjectionDeep
  private DuckDBParquetInputField[] fields = new DuckDBParquetInputField[ 0 ];

  @Injection( name = "UNION_BY_NAME" )
  private boolean unionByName = true;

  @Injection( name = "HIVE_PARTITIONING" )
  private boolean hivePartitioning;

  @Injection( name = "ALLOW_MISSING_FILES" )
  private boolean allowMissingFiles;

  @Injection( name = "INCLUDE_FILENAME" )
  private boolean includeFilename;

  @Injection( name = "FILENAME_FIELD" )
  private String filenameField = "filename";

  @Injection( name = "ROW_LIMIT" )
  private String rowLimit;

  @Injection( name = "MEMORY_LIMIT" )
  private String memoryLimit;

  /** PARQUET (files, folders, wildcards), DELTA or ICEBERG (table folders). */
  @Injection( name = "TABLE_FORMAT" )
  private String tableFormat = "PARQUET";

  @Override
  public void setDefault() {
    fileNames = new String[ 0 ];
    fields = new DuckDBParquetInputField[ 0 ];
    unionByName = true;
    hivePartitioning = false;
    allowMissingFiles = false;
    includeFilename = false;
    filenameField = "filename";
    rowLimit = null;
    memoryLimit = null;
    tableFormat = "PARQUET";
  }

  @Override
  public Object clone() {
    DuckDBParquetInputMeta copy = (DuckDBParquetInputMeta) super.clone();
    copy.fileNames = fileNames.clone();
    copy.fields = new DuckDBParquetInputField[ fields.length ];
    for ( int i = 0; i < fields.length; i++ ) {
      copy.fields[ i ] = fields[ i ].clone();
    }
    return copy;
  }

  /** The PDI value for one configured field, with its length, precision and format applied. */
  public static ValueMetaInterface valueMeta( DuckDBParquetInputField field, String origin )
    throws KettlePluginException {
    ValueMetaInterface meta = ValueMetaFactory.createValueMeta( field.getEffectiveName(), field.getType() );
    meta.setLength( field.getLength(), field.getPrecision() );
    if ( field.getFormat() != null && !field.getFormat().isEmpty() ) {
      meta.setConversionMask( field.getFormat() );
    }
    meta.setOrigin( origin );
    return meta;
  }

  /** The fields as the reader expects them. */
  public List<ParquetRowReader.Field> readerFields( String origin ) throws KettlePluginException {
    List<ParquetRowReader.Field> result = new ArrayList<>();
    for ( DuckDBParquetInputField field : fields ) {
      result.add( new ParquetRowReader.Field( field.getColumn(), valueMeta( field, origin ) ) );
    }
    return result;
  }

  @Override
  public void getFields( RowMetaInterface row, String origin, RowMetaInterface[] info, StepMeta nextStep,
                         VariableSpace space, Repository repository, IMetaStore metaStore )
    throws KettleStepException {
    row.clear(); // an input step starts a new stream
    try {
      for ( DuckDBParquetInputField field : fields ) {
        row.addValueMeta( valueMeta( field, origin ) );
      }
    } catch ( KettlePluginException e ) {
      throw new KettleStepException( e );
    }
    if ( includeFilename ) {
      ValueMetaInterface filename = new ValueMetaString( space.environmentSubstitute( filenameField ) );
      filename.setOrigin( origin );
      row.addValueMeta( filename );
    }
  }

  @Override
  public String getXML() {
    StringBuilder xml = new StringBuilder( 512 );
    xml.append( "    <files>" ).append( Const.CR );
    for ( String name : fileNames ) {
      xml.append( "      " ).append( XMLHandler.addTagValue( "name", name ) );
    }
    xml.append( "    </files>" ).append( Const.CR );
    xml.append( "    " ).append( XMLHandler.addTagValue( "union_by_name", unionByName ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "hive_partitioning", hivePartitioning ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "allow_missing_files", allowMissingFiles ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "include_filename", includeFilename ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "filename_field", filenameField ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "row_limit", rowLimit ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "memory_limit", memoryLimit ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "table_format", tableFormat ) );
    xml.append( "    <fields>" ).append( Const.CR );
    for ( DuckDBParquetInputField field : fields ) {
      xml.append( "      <field>" ).append( Const.CR );
      xml.append( "        " ).append( XMLHandler.addTagValue( "column", field.getColumn() ) );
      xml.append( "        " ).append( XMLHandler.addTagValue( "name", field.getName() ) );
      xml.append( "        " ).append( XMLHandler.addTagValue( "type", field.getTypeDesc() ) );
      xml.append( "        " ).append( XMLHandler.addTagValue( "format", field.getFormat() ) );
      xml.append( "        " ).append( XMLHandler.addTagValue( "length", field.getLength() ) );
      xml.append( "        " ).append( XMLHandler.addTagValue( "precision", field.getPrecision() ) );
      xml.append( "      </field>" ).append( Const.CR );
    }
    xml.append( "    </fields>" ).append( Const.CR );
    return xml.toString();
  }

  @Override
  public void loadXML( Node stepnode, List<DatabaseMeta> databases, IMetaStore metaStore )
    throws KettleXMLException {
    try {
      Node files = XMLHandler.getSubNode( stepnode, "files" );
      int fileCount = XMLHandler.countNodes( files, "name" );
      fileNames = new String[ fileCount ];
      for ( int i = 0; i < fileCount; i++ ) {
        fileNames[ i ] = XMLHandler.getNodeValue( XMLHandler.getSubNodeByNr( files, "name", i ) );
      }
      unionByName = !"N".equalsIgnoreCase( XMLHandler.getTagValue( stepnode, "union_by_name" ) );
      hivePartitioning = "Y".equalsIgnoreCase( XMLHandler.getTagValue( stepnode, "hive_partitioning" ) );
      allowMissingFiles = "Y".equalsIgnoreCase( XMLHandler.getTagValue( stepnode, "allow_missing_files" ) );
      includeFilename = "Y".equalsIgnoreCase( XMLHandler.getTagValue( stepnode, "include_filename" ) );
      filenameField = XMLHandler.getTagValue( stepnode, "filename_field" );
      rowLimit = XMLHandler.getTagValue( stepnode, "row_limit" );
      memoryLimit = XMLHandler.getTagValue( stepnode, "memory_limit" );
      tableFormat = Const.NVL( XMLHandler.getTagValue( stepnode, "table_format" ), "PARQUET" );

      Node fieldsNode = XMLHandler.getSubNode( stepnode, "fields" );
      int fieldCount = XMLHandler.countNodes( fieldsNode, "field" );
      fields = new DuckDBParquetInputField[ fieldCount ];
      for ( int i = 0; i < fieldCount; i++ ) {
        Node node = XMLHandler.getSubNodeByNr( fieldsNode, "field", i );
        DuckDBParquetInputField field = new DuckDBParquetInputField();
        field.setColumn( XMLHandler.getTagValue( node, "column" ) );
        field.setName( XMLHandler.getTagValue( node, "name" ) );
        field.setTypeDesc( XMLHandler.getTagValue( node, "type" ) );
        field.setFormat( XMLHandler.getTagValue( node, "format" ) );
        field.setLength( Const.toInt( XMLHandler.getTagValue( node, "length" ), -1 ) );
        field.setPrecision( Const.toInt( XMLHandler.getTagValue( node, "precision" ), -1 ) );
        fields[ i ] = field;
      }
    } catch ( Exception e ) {
      throw new KettleXMLException( "Unable to load the DuckDB Parquet Input step from XML", e );
    }
  }

  @Override
  public void saveRep( Repository rep, IMetaStore metaStore, ObjectId transformationId, ObjectId stepId )
    throws KettleException {
    for ( int i = 0; i < fileNames.length; i++ ) {
      rep.saveStepAttribute( transformationId, stepId, i, "file_name", fileNames[ i ] );
    }
    rep.saveStepAttribute( transformationId, stepId, "union_by_name", unionByName );
    rep.saveStepAttribute( transformationId, stepId, "hive_partitioning", hivePartitioning );
    rep.saveStepAttribute( transformationId, stepId, "allow_missing_files", allowMissingFiles );
    rep.saveStepAttribute( transformationId, stepId, "include_filename", includeFilename );
    rep.saveStepAttribute( transformationId, stepId, "filename_field", filenameField );
    rep.saveStepAttribute( transformationId, stepId, "row_limit", rowLimit );
    rep.saveStepAttribute( transformationId, stepId, "memory_limit", memoryLimit );
    rep.saveStepAttribute( transformationId, stepId, "table_format", tableFormat );
    for ( int i = 0; i < fields.length; i++ ) {
      DuckDBParquetInputField field = fields[ i ];
      rep.saveStepAttribute( transformationId, stepId, i, "field_column", field.getColumn() );
      rep.saveStepAttribute( transformationId, stepId, i, "field_name", field.getName() );
      rep.saveStepAttribute( transformationId, stepId, i, "field_type", field.getTypeDesc() );
      rep.saveStepAttribute( transformationId, stepId, i, "field_format", field.getFormat() );
      rep.saveStepAttribute( transformationId, stepId, i, "field_length", field.getLength() );
      rep.saveStepAttribute( transformationId, stepId, i, "field_precision", field.getPrecision() );
    }
  }

  @Override
  public void readRep( Repository rep, IMetaStore metaStore, ObjectId stepId, List<DatabaseMeta> databases )
    throws KettleException {
    int fileCount = rep.countNrStepAttributes( stepId, "file_name" );
    fileNames = new String[ fileCount ];
    for ( int i = 0; i < fileCount; i++ ) {
      fileNames[ i ] = rep.getStepAttributeString( stepId, i, "file_name" );
    }
    unionByName = rep.getStepAttributeBoolean( stepId, 0, "union_by_name", true );
    hivePartitioning = rep.getStepAttributeBoolean( stepId, "hive_partitioning" );
    allowMissingFiles = rep.getStepAttributeBoolean( stepId, "allow_missing_files" );
    includeFilename = rep.getStepAttributeBoolean( stepId, "include_filename" );
    filenameField = rep.getStepAttributeString( stepId, "filename_field" );
    rowLimit = rep.getStepAttributeString( stepId, "row_limit" );
    memoryLimit = rep.getStepAttributeString( stepId, "memory_limit" );
    tableFormat = Const.NVL( rep.getStepAttributeString( stepId, "table_format" ), "PARQUET" );
    int fieldCount = rep.countNrStepAttributes( stepId, "field_column" );
    fields = new DuckDBParquetInputField[ fieldCount ];
    for ( int i = 0; i < fieldCount; i++ ) {
      DuckDBParquetInputField field = new DuckDBParquetInputField();
      field.setColumn( rep.getStepAttributeString( stepId, i, "field_column" ) );
      field.setName( rep.getStepAttributeString( stepId, i, "field_name" ) );
      field.setTypeDesc( rep.getStepAttributeString( stepId, i, "field_type" ) );
      field.setFormat( rep.getStepAttributeString( stepId, i, "field_format" ) );
      field.setLength( (int) rep.getStepAttributeInteger( stepId, i, "field_length" ) );
      field.setPrecision( (int) rep.getStepAttributeInteger( stepId, i, "field_precision" ) );
      fields[ i ] = field;
    }
  }

  @Override
  public void check( List<CheckResultInterface> remarks, TransMeta transMeta, StepMeta stepMeta,
                     RowMetaInterface prev, String[] input, String[] output, RowMetaInterface info,
                     VariableSpace space, Repository repository, IMetaStore metaStore ) {
    boolean hasFile = false;
    for ( String name : fileNames ) {
      hasFile |= name != null && !name.trim().isEmpty();
    }
    remarks.add( new CheckResult( hasFile ? CheckResultInterface.TYPE_RESULT_OK : CheckResultInterface.TYPE_RESULT_ERROR,
      BaseMessages.getString( PKG, hasFile ? "DuckDBParquetInput.Check.FilesOk" : "DuckDBParquetInput.Check.NoFiles" ),
      stepMeta ) );
    if ( fields.length == 0 && !includeFilename ) {
      remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_ERROR,
        BaseMessages.getString( PKG, "DuckDBParquetInput.Check.NoFields" ), stepMeta ) );
    }
    if ( input.length > 0 ) {
      remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_WARNING,
        BaseMessages.getString( PKG, "DuckDBParquetInput.Check.IgnoresInput" ), stepMeta ) );
    }
  }

  @Override
  public StepInterface getStep( StepMeta stepMeta, StepDataInterface stepDataInterface, int copyNr,
                                TransMeta transMeta, Trans trans ) {
    return new DuckDBParquetInput( stepMeta, stepDataInterface, copyNr, transMeta, trans );
  }

  @Override
  public StepDataInterface getStepData() {
    return new DuckDBParquetInputData();
  }

  @Override
  public String getDialogClassName() {
    return "com.crosswalkdata.di.ui.trans.steps.parquet.input.DuckDBParquetInputDialog";
  }

  public String[] getFileNames() {
    return fileNames;
  }

  public void setFileNames( String[] fileNames ) {
    this.fileNames = fileNames == null ? new String[ 0 ] : fileNames;
  }

  public DuckDBParquetInputField[] getFields() {
    return fields;
  }

  public void setFields( DuckDBParquetInputField[] fields ) {
    this.fields = fields == null ? new DuckDBParquetInputField[ 0 ] : fields;
  }

  public boolean isUnionByName() {
    return unionByName;
  }

  public void setUnionByName( boolean unionByName ) {
    this.unionByName = unionByName;
  }

  public boolean isHivePartitioning() {
    return hivePartitioning;
  }

  public void setHivePartitioning( boolean hivePartitioning ) {
    this.hivePartitioning = hivePartitioning;
  }

  public boolean isAllowMissingFiles() {
    return allowMissingFiles;
  }

  public void setAllowMissingFiles( boolean allowMissingFiles ) {
    this.allowMissingFiles = allowMissingFiles;
  }

  public boolean isIncludeFilename() {
    return includeFilename;
  }

  public void setIncludeFilename( boolean includeFilename ) {
    this.includeFilename = includeFilename;
  }

  public String getFilenameField() {
    return filenameField;
  }

  public void setFilenameField( String filenameField ) {
    this.filenameField = filenameField;
  }

  public String getRowLimit() {
    return rowLimit;
  }

  public void setRowLimit( String rowLimit ) {
    this.rowLimit = rowLimit;
  }

  public String getTableFormat() {
    return tableFormat;
  }

  public void setTableFormat( String tableFormat ) {
    this.tableFormat = tableFormat;
  }

  public String getMemoryLimit() {
    return memoryLimit;
  }

  public void setMemoryLimit( String memoryLimit ) {
    this.memoryLimit = memoryLimit;
  }
}
