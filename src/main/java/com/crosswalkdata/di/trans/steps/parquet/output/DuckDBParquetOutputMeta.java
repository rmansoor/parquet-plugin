package com.crosswalkdata.di.trans.steps.parquet.output;

import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowWriter;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetTypes;
import org.pentaho.di.core.CheckResult;
import org.pentaho.di.core.CheckResultInterface;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.annotations.Step;
import org.pentaho.di.core.database.DatabaseMeta;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.exception.KettleXMLException;
import org.pentaho.di.core.injection.Injection;
import org.pentaho.di.core.injection.InjectionDeep;
import org.pentaho.di.core.injection.InjectionSupported;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.row.ValueMetaInterface;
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

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/** Settings of the "DuckDB Parquet Output" step. */
@Step(
  id = "DuckDBParquetOutput",
  name = "DuckDBParquetOutput.Name",
  description = "DuckDBParquetOutput.Description",
  image = "com/crosswalkdata/di/trans/steps/parquet/output/parquet-output.svg",
  categoryDescription = "i18n:org.pentaho.di.trans.step:BaseStep.Category.Output",
  i18nPackageName = "com.crosswalkdata.di.trans.steps.parquet.output",
  documentationUrl = "DuckDBParquetOutput.DocumentationURL" )
@InjectionSupported( localizationPrefix = "DuckDBParquetOutput.Injection.", groups = { "FIELDS" } )
public class DuckDBParquetOutputMeta extends BaseStepMeta implements StepMetaInterface {

  private static final Class<?> PKG = DuckDBParquetOutputMeta.class;

  @Injection( name = "FILENAME" )
  private String filename;

  @Injection( name = "EXTENSION" )
  private String extension = "parquet";

  @Injection( name = "OVERWRITE" )
  private boolean overwrite;

  @Injection( name = "CREATE_PARENT_FOLDER" )
  private boolean createParentFolder = true;

  @Injection( name = "INCLUDE_DATE" )
  private boolean includeDate;

  @Injection( name = "INCLUDE_TIME" )
  private boolean includeTime;

  @Injection( name = "SPECIFY_DATE_FORMAT" )
  private boolean specifyDateFormat;

  @Injection( name = "DATE_FORMAT" )
  private String dateFormat;

  @Injection( name = "ADD_TO_RESULT" )
  private boolean addToResult = true;

  @Injection( name = "COMPRESSION" )
  private String compression = "SNAPPY";

  @Injection( name = "ROW_GROUP_SIZE" )
  private String rowGroupSize;

  @Injection( name = "MEMORY_LIMIT" )
  private String memoryLimit;

  @InjectionDeep
  private DuckDBParquetOutputField[] fields = new DuckDBParquetOutputField[ 0 ];

  @Override
  public void setDefault() {
    filename = "${Internal.Entry.Current.Directory}/output";
    extension = "parquet";
    overwrite = false;
    createParentFolder = true;
    includeDate = false;
    includeTime = false;
    specifyDateFormat = false;
    dateFormat = null;
    addToResult = true;
    compression = "SNAPPY";
    rowGroupSize = null;
    memoryLimit = null;
    fields = new DuckDBParquetOutputField[ 0 ];
  }

  @Override
  public Object clone() {
    DuckDBParquetOutputMeta copy = (DuckDBParquetOutputMeta) super.clone();
    copy.fields = new DuckDBParquetOutputField[ fields.length ];
    for ( int i = 0; i < fields.length; i++ ) {
      copy.fields[ i ] = fields[ i ].clone();
    }
    return copy;
  }

  /** The file name to write, with variables, the optional date/time stamp and the extension applied. */
  public String buildFilename( VariableSpace space, Date now ) {
    return buildFilename( space, now, -1 );
  }

  /**
   * As {@link #buildFilename(VariableSpace, Date)}, adding {@code _<copyNr>} when the step runs in several copies so
   * that each copy writes its own file.
   */
  public String buildFilename( VariableSpace space, Date now, int copyNr ) {
    StringBuilder name = new StringBuilder( space.environmentSubstitute( Const.NVL( filename, "" ) ) );
    if ( specifyDateFormat && !Const.isEmpty( dateFormat ) ) {
      name.append( '_' ).append( new SimpleDateFormat( space.environmentSubstitute( dateFormat ) ).format( now ) );
    } else {
      if ( includeDate ) {
        name.append( '_' ).append( new SimpleDateFormat( "yyyyMMdd" ).format( now ) );
      }
      if ( includeTime ) {
        name.append( '_' ).append( new SimpleDateFormat( "HHmmss" ).format( now ) );
      }
    }
    if ( copyNr >= 0 ) {
      name.append( '_' ).append( copyNr );
    }
    String ext = space.environmentSubstitute( Const.NVL( extension, "" ) ).trim();
    if ( !ext.isEmpty() && !name.toString().endsWith( "." + ext ) ) {
      name.append( '.' ).append( ext );
    }
    return name.toString();
  }

  /**
   * The output columns for the given stream layout. With no fields configured, every stream field is written with
   * a type derived from its PDI type.
   */
  public List<ParquetRowWriter.Column> columns( RowMetaInterface stream, VariableSpace space )
    throws KettleException {
    List<ParquetRowWriter.Column> columns = new ArrayList<>();
    if ( fields.length == 0 ) {
      for ( int i = 0; i < stream.size(); i++ ) {
        ValueMetaInterface source = stream.getValueMeta( i );
        columns.add( column( source.getName(), null, null, null, source, i ) );
      }
      return columns;
    }
    for ( DuckDBParquetOutputField field : fields ) {
      String streamName = space.environmentSubstitute( field.getStreamField() );
      int index = stream.indexOfValue( streamName );
      if ( index < 0 ) {
        throw new KettleException( "Field '" + streamName + "' is not in the incoming stream" );
      }
      columns.add( column( space.environmentSubstitute( field.getEffectiveColumn() ),
        space.environmentSubstitute( field.getParquetType() ), space.environmentSubstitute( field.getPrecision() ),
        space.environmentSubstitute( field.getScale() ), stream.getValueMeta( index ), index ) );
    }
    return columns;
  }

  private static ParquetRowWriter.Column column( String name, String configuredType, String precision,
                                                 String scale, ValueMetaInterface source, int index )
    throws KettleException {
    String type;
    if ( Const.isEmpty( configuredType ) ) {
      type = ParquetTypes.defaultOutputType( source.getType() );
    } else {
      type = ParquetTypes.canonicalOutputType( configuredType );
      if ( type == null ) {
        throw new KettleException( "Parquet type '" + configuredType + "' of column '" + name
          + "' is not supported" );
      }
    }
    if ( source.getType() == ValueMetaInterface.TYPE_SERIALIZABLE ) {
      throw new KettleException( "Field '" + source.getName() + "' is a Serializable value and cannot be written" );
    }
    int p = Const.toInt( precision, -1 );
    int s = Const.toInt( scale, -1 );
    if ( "DECIMAL".equals( type ) ) {
      // Fall back to the PDI field's length/precision, then to the defaults used by the classic Parquet steps.
      if ( p <= 0 ) {
        p = source.getLength() > 0 && source.getLength() <= ParquetTypes.MAX_DECIMAL_PRECISION
          ? source.getLength() : ParquetTypes.DEFAULT_DECIMAL_PRECISION;
      }
      if ( s < 0 ) {
        s = source.getPrecision() >= 0 && source.getPrecision() <= p
          ? source.getPrecision() : Math.min( ParquetTypes.DEFAULT_DECIMAL_SCALE, p );
      }
    }
    return new ParquetRowWriter.Column( name, type, p, s, source, index );
  }

  @Override
  public void getFields( RowMetaInterface row, String origin, RowMetaInterface[] info, StepMeta nextStep,
                         VariableSpace space, Repository repository, IMetaStore metaStore ) {
    // rows pass through unchanged
  }

  @Override
  public String getXML() {
    StringBuilder xml = new StringBuilder( 512 );
    xml.append( "    " ).append( XMLHandler.addTagValue( "filename", filename ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "extension", extension ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "overwrite", overwrite ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "create_parent_folder", createParentFolder ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "include_date", includeDate ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "include_time", includeTime ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "specify_date_format", specifyDateFormat ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "date_format", dateFormat ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "add_to_result", addToResult ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "compression", compression ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "row_group_size", rowGroupSize ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "memory_limit", memoryLimit ) );
    xml.append( "    <fields>" ).append( Const.CR );
    for ( DuckDBParquetOutputField field : fields ) {
      xml.append( "      <field>" ).append( Const.CR );
      xml.append( "        " ).append( XMLHandler.addTagValue( "stream_name", field.getStreamField() ) );
      xml.append( "        " ).append( XMLHandler.addTagValue( "column", field.getColumn() ) );
      xml.append( "        " ).append( XMLHandler.addTagValue( "parquet_type", field.getParquetType() ) );
      xml.append( "        " ).append( XMLHandler.addTagValue( "precision", field.getPrecision() ) );
      xml.append( "        " ).append( XMLHandler.addTagValue( "scale", field.getScale() ) );
      xml.append( "      </field>" ).append( Const.CR );
    }
    xml.append( "    </fields>" ).append( Const.CR );
    return xml.toString();
  }

  @Override
  public void loadXML( Node stepnode, List<DatabaseMeta> databases, IMetaStore metaStore )
    throws KettleXMLException {
    try {
      filename = XMLHandler.getTagValue( stepnode, "filename" );
      extension = XMLHandler.getTagValue( stepnode, "extension" );
      overwrite = "Y".equalsIgnoreCase( XMLHandler.getTagValue( stepnode, "overwrite" ) );
      createParentFolder = !"N".equalsIgnoreCase( XMLHandler.getTagValue( stepnode, "create_parent_folder" ) );
      includeDate = "Y".equalsIgnoreCase( XMLHandler.getTagValue( stepnode, "include_date" ) );
      includeTime = "Y".equalsIgnoreCase( XMLHandler.getTagValue( stepnode, "include_time" ) );
      specifyDateFormat = "Y".equalsIgnoreCase( XMLHandler.getTagValue( stepnode, "specify_date_format" ) );
      dateFormat = XMLHandler.getTagValue( stepnode, "date_format" );
      addToResult = !"N".equalsIgnoreCase( XMLHandler.getTagValue( stepnode, "add_to_result" ) );
      compression = XMLHandler.getTagValue( stepnode, "compression" );
      rowGroupSize = XMLHandler.getTagValue( stepnode, "row_group_size" );
      memoryLimit = XMLHandler.getTagValue( stepnode, "memory_limit" );
      Node fieldsNode = XMLHandler.getSubNode( stepnode, "fields" );
      int count = XMLHandler.countNodes( fieldsNode, "field" );
      fields = new DuckDBParquetOutputField[ count ];
      for ( int i = 0; i < count; i++ ) {
        Node node = XMLHandler.getSubNodeByNr( fieldsNode, "field", i );
        DuckDBParquetOutputField field = new DuckDBParquetOutputField();
        field.setStreamField( XMLHandler.getTagValue( node, "stream_name" ) );
        field.setColumn( XMLHandler.getTagValue( node, "column" ) );
        field.setParquetType( XMLHandler.getTagValue( node, "parquet_type" ) );
        field.setPrecision( XMLHandler.getTagValue( node, "precision" ) );
        field.setScale( XMLHandler.getTagValue( node, "scale" ) );
        fields[ i ] = field;
      }
    } catch ( Exception e ) {
      throw new KettleXMLException( "Unable to load the DuckDB Parquet Output step from XML", e );
    }
  }

  @Override
  public void saveRep( Repository rep, IMetaStore metaStore, ObjectId transformationId, ObjectId stepId )
    throws KettleException {
    rep.saveStepAttribute( transformationId, stepId, "filename", filename );
    rep.saveStepAttribute( transformationId, stepId, "extension", extension );
    rep.saveStepAttribute( transformationId, stepId, "overwrite", overwrite );
    rep.saveStepAttribute( transformationId, stepId, "create_parent_folder", createParentFolder );
    rep.saveStepAttribute( transformationId, stepId, "include_date", includeDate );
    rep.saveStepAttribute( transformationId, stepId, "include_time", includeTime );
    rep.saveStepAttribute( transformationId, stepId, "specify_date_format", specifyDateFormat );
    rep.saveStepAttribute( transformationId, stepId, "date_format", dateFormat );
    rep.saveStepAttribute( transformationId, stepId, "add_to_result", addToResult );
    rep.saveStepAttribute( transformationId, stepId, "compression", compression );
    rep.saveStepAttribute( transformationId, stepId, "row_group_size", rowGroupSize );
    rep.saveStepAttribute( transformationId, stepId, "memory_limit", memoryLimit );
    for ( int i = 0; i < fields.length; i++ ) {
      rep.saveStepAttribute( transformationId, stepId, i, "field_stream_name", fields[ i ].getStreamField() );
      rep.saveStepAttribute( transformationId, stepId, i, "field_column", fields[ i ].getColumn() );
      rep.saveStepAttribute( transformationId, stepId, i, "field_parquet_type", fields[ i ].getParquetType() );
      rep.saveStepAttribute( transformationId, stepId, i, "field_precision", fields[ i ].getPrecision() );
      rep.saveStepAttribute( transformationId, stepId, i, "field_scale", fields[ i ].getScale() );
    }
  }

  @Override
  public void readRep( Repository rep, IMetaStore metaStore, ObjectId stepId, List<DatabaseMeta> databases )
    throws KettleException {
    filename = rep.getStepAttributeString( stepId, "filename" );
    extension = rep.getStepAttributeString( stepId, "extension" );
    overwrite = rep.getStepAttributeBoolean( stepId, "overwrite" );
    createParentFolder = rep.getStepAttributeBoolean( stepId, 0, "create_parent_folder", true );
    includeDate = rep.getStepAttributeBoolean( stepId, "include_date" );
    includeTime = rep.getStepAttributeBoolean( stepId, "include_time" );
    specifyDateFormat = rep.getStepAttributeBoolean( stepId, "specify_date_format" );
    dateFormat = rep.getStepAttributeString( stepId, "date_format" );
    addToResult = rep.getStepAttributeBoolean( stepId, 0, "add_to_result", true );
    compression = rep.getStepAttributeString( stepId, "compression" );
    rowGroupSize = rep.getStepAttributeString( stepId, "row_group_size" );
    memoryLimit = rep.getStepAttributeString( stepId, "memory_limit" );
    int count = rep.countNrStepAttributes( stepId, "field_stream_name" );
    fields = new DuckDBParquetOutputField[ count ];
    for ( int i = 0; i < count; i++ ) {
      DuckDBParquetOutputField field = new DuckDBParquetOutputField();
      field.setStreamField( rep.getStepAttributeString( stepId, i, "field_stream_name" ) );
      field.setColumn( rep.getStepAttributeString( stepId, i, "field_column" ) );
      field.setParquetType( rep.getStepAttributeString( stepId, i, "field_parquet_type" ) );
      field.setPrecision( rep.getStepAttributeString( stepId, i, "field_precision" ) );
      field.setScale( rep.getStepAttributeString( stepId, i, "field_scale" ) );
      fields[ i ] = field;
    }
  }

  @Override
  public void check( List<CheckResultInterface> remarks, TransMeta transMeta, StepMeta stepMeta,
                     RowMetaInterface prev, String[] input, String[] output, RowMetaInterface info,
                     VariableSpace space, Repository repository, IMetaStore metaStore ) {
    if ( Const.isEmpty( filename ) ) {
      remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_ERROR,
        BaseMessages.getString( PKG, "DuckDBParquetOutput.Check.NoFilename" ), stepMeta ) );
    }
    if ( input.length == 0 ) {
      remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_ERROR,
        BaseMessages.getString( PKG, "DuckDBParquetOutput.Check.NoInput" ), stepMeta ) );
    }
    if ( prev != null && prev.size() > 0 ) {
      try {
        columns( prev, space );
        remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_OK,
          BaseMessages.getString( PKG, "DuckDBParquetOutput.Check.FieldsOk" ), stepMeta ) );
      } catch ( KettleException e ) {
        remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_ERROR, e.getMessage(), stepMeta ) );
      }
    }
    try {
      compressionCodec( space );
    } catch ( IllegalArgumentException e ) {
      remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_ERROR, e.getMessage(), stepMeta ) );
    }
  }

  /** The configured compression, validated. */
  public String compressionCodec( VariableSpace space ) {
    String value = space.environmentSubstitute( compression );
    if ( Const.isEmpty( value ) ) {
      return "SNAPPY";
    }
    for ( String supported : ParquetRowWriter.COMPRESSIONS ) {
      if ( supported.equalsIgnoreCase( value.trim() ) ) {
        return supported;
      }
    }
    if ( "NONE".equalsIgnoreCase( value.trim() ) ) {
      return "UNCOMPRESSED";
    }
    throw new IllegalArgumentException( "Unsupported Parquet compression '" + value + "'. Use one of: "
      + String.join( ", ", ParquetRowWriter.COMPRESSIONS ) );
  }

  @Override
  public StepInterface getStep( StepMeta stepMeta, StepDataInterface stepDataInterface, int copyNr,
                                TransMeta transMeta, Trans trans ) {
    return new DuckDBParquetOutput( stepMeta, stepDataInterface, copyNr, transMeta, trans );
  }

  @Override
  public StepDataInterface getStepData() {
    return new DuckDBParquetOutputData();
  }

  @Override
  public String getDialogClassName() {
    return "com.crosswalkdata.di.ui.trans.steps.parquet.output.DuckDBParquetOutputDialog";
  }

  public String getFilename() {
    return filename;
  }

  public void setFilename( String filename ) {
    this.filename = filename;
  }

  public String getExtension() {
    return extension;
  }

  public void setExtension( String extension ) {
    this.extension = extension;
  }

  public boolean isOverwrite() {
    return overwrite;
  }

  public void setOverwrite( boolean overwrite ) {
    this.overwrite = overwrite;
  }

  public boolean isCreateParentFolder() {
    return createParentFolder;
  }

  public void setCreateParentFolder( boolean createParentFolder ) {
    this.createParentFolder = createParentFolder;
  }

  public boolean isIncludeDate() {
    return includeDate;
  }

  public void setIncludeDate( boolean includeDate ) {
    this.includeDate = includeDate;
  }

  public boolean isIncludeTime() {
    return includeTime;
  }

  public void setIncludeTime( boolean includeTime ) {
    this.includeTime = includeTime;
  }

  public boolean isSpecifyDateFormat() {
    return specifyDateFormat;
  }

  public void setSpecifyDateFormat( boolean specifyDateFormat ) {
    this.specifyDateFormat = specifyDateFormat;
  }

  public String getDateFormat() {
    return dateFormat;
  }

  public void setDateFormat( String dateFormat ) {
    this.dateFormat = dateFormat;
  }

  public boolean isAddToResult() {
    return addToResult;
  }

  public void setAddToResult( boolean addToResult ) {
    this.addToResult = addToResult;
  }

  public String getCompression() {
    return compression;
  }

  public void setCompression( String compression ) {
    this.compression = compression;
  }

  public String getRowGroupSize() {
    return rowGroupSize;
  }

  public void setRowGroupSize( String rowGroupSize ) {
    this.rowGroupSize = rowGroupSize;
  }

  public String getMemoryLimit() {
    return memoryLimit;
  }

  public void setMemoryLimit( String memoryLimit ) {
    this.memoryLimit = memoryLimit;
  }

  public DuckDBParquetOutputField[] getFields() {
    return fields;
  }

  public void setFields( DuckDBParquetOutputField[] fields ) {
    this.fields = fields == null ? new DuckDBParquetOutputField[ 0 ] : fields;
  }
}
