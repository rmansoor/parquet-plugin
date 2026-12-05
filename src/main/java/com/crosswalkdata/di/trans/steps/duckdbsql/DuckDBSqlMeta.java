package com.crosswalkdata.di.trans.steps.duckdbsql;

import com.crosswalkdata.di.trans.steps.parquet.input.DuckDBParquetInputField;
import com.crosswalkdata.di.trans.steps.parquet.input.DuckDBParquetInputMeta;
import com.crosswalkdata.di.trans.steps.parquet.output.DuckDBParquetOutputMeta;
import com.crosswalkdata.di.trans.steps.parquet.util.DuckDB;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetColumn;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowReader;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowWriter;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetTypes;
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

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Settings of the "DuckDB SQL" step: runs a SQL query in an embedded DuckDB engine over the incoming rows (as a
 * table) and/or files read directly by DuckDB, and emits the result rows.
 */
@Step(
  id = "DuckDBSQL",
  name = "DuckDBSql.Name",
  description = "DuckDBSql.Description",
  image = "com/crosswalkdata/di/trans/steps/duckdbsql/duckdb-sql.svg",
  categoryDescription = "i18n:org.pentaho.di.trans.step:BaseStep.Category.Transform",
  i18nPackageName = "com.crosswalkdata.di.trans.steps.duckdbsql",
  documentationUrl = "DuckDBSql.DocumentationURL" )
@InjectionSupported( localizationPrefix = "DuckDBSql.Injection.", groups = { "FIELDS" } )
public class DuckDBSqlMeta extends BaseStepMeta implements StepMetaInterface {

  private static final Class<?> PKG = DuckDBSqlMeta.class;

  @Injection( name = "SQL" )
  private String sql;

  @Injection( name = "REPLACE_VARIABLES" )
  private boolean replaceVariables = true;

  /** The table holding the incoming rows. */
  @Injection( name = "INPUT_TABLE" )
  private String inputTable = "input";

  @Injection( name = "MEMORY_LIMIT" )
  private String memoryLimit;

  /** The visual query builder's model (see QueryModelXml), so it reopens where it was left; null if never used. */
  private String builderModel;

  /** The SQL the builder last generated, to tell whether the SQL was edited by hand since. */
  private String builderSql;

  /** Output fields; empty derives them from the query. */
  @InjectionDeep
  private DuckDBParquetInputField[] fields = new DuckDBParquetInputField[ 0 ];

  @Override
  public void setDefault() {
    sql = defaultSql();
    replaceVariables = true;
    inputTable = "input";
    memoryLimit = null;
    builderModel = null;
    builderSql = null;
    fields = new DuckDBParquetInputField[ 0 ];
  }

  /** The SQL a new step starts with. */
  public String defaultSql() {
    return "SELECT *\nFROM input";
  }

  @Override
  public Object clone() {
    DuckDBSqlMeta copy = (DuckDBSqlMeta) super.clone();
    copy.fields = new DuckDBParquetInputField[ fields.length ];
    for ( int i = 0; i < fields.length; i++ ) {
      copy.fields[ i ] = fields[ i ].clone();
    }
    return copy;
  }

  /** The query to run, with variables substituted when enabled. */
  public String query( VariableSpace space ) {
    String q = Const.NVL( sql, "" );
    return replaceVariables ? space.environmentSubstitute( q ) : q;
  }

  public String tableName( VariableSpace space ) {
    String t = space.environmentSubstitute( inputTable );
    return Const.isEmpty( t ) ? "input" : t.trim();
  }

  /** The DuckDB columns that hold the incoming rows: every field, typed from its PDI type. */
  /** The DuckDB columns for a row layout (used by the visual query builder for the stream source). */
  public static List<ParquetRowWriter.Column> inputColumnsFor( RowMetaInterface layout, VariableSpace space )
    throws KettleException {
    return inputColumns( layout, space );
  }

  static List<ParquetRowWriter.Column> inputColumns( RowMetaInterface layout, VariableSpace space )
    throws KettleException {
    DuckDBParquetOutputMeta allFields = new DuckDBParquetOutputMeta();
    allFields.setDefault();
    return allFields.columns( layout, space );
  }

  /**
   * Describes the query's result columns. When the step has incoming rows, an empty input table with their layout
   * is created first so the query can reference it.
   */
  public List<ParquetColumn> describe( RowMetaInterface incoming, VariableSpace space ) throws KettleException {
    try ( Connection duckDb = DuckDB.open( null, space.environmentSubstitute( memoryLimit ) ) ) {
      if ( incoming != null && !incoming.isEmpty() ) {
        try ( ParquetRowWriter table = ParquetRowWriter.loadInto( duckDb, tableName( space ),
          inputColumns( incoming, space ) ) ) {
          table.endLoad();
        }
      }
      return ParquetColumn.describeQuery( duckDb, query( space ) );
    } catch ( SQLException e ) {
      throw new KettleException( BaseMessages.getString( PKG, "DuckDBSql.Error.Query", e.getMessage() ), e );
    }
  }

  /** The configured fields, or fields derived from the query when none are configured. */
  public DuckDBParquetInputField[] effectiveFields( RowMetaInterface incoming, VariableSpace space )
    throws KettleException {
    if ( fields.length > 0 ) {
      return fields;
    }
    List<DuckDBParquetInputField> derived = new ArrayList<>();
    for ( ParquetColumn column : describe( incoming, space ) ) {
      DuckDBParquetInputField f = new DuckDBParquetInputField( column.getName(), column.getName(),
        ParquetTypes.suggestedKettleType( column.getType() ) );
      int precision = ParquetTypes.decimalPrecision( column.getType() );
      if ( precision > 0 ) {
        f.setLength( precision );
        f.setPrecision( ParquetTypes.decimalScale( column.getType() ) );
      }
      derived.add( f );
    }
    return derived.toArray( new DuckDBParquetInputField[ 0 ] );
  }

  public static List<ParquetRowReader.Field> readerFields( DuckDBParquetInputField[] fields, String origin )
    throws KettlePluginException {
    List<ParquetRowReader.Field> out = new ArrayList<>();
    for ( DuckDBParquetInputField f : fields ) {
      out.add( new ParquetRowReader.Field( f.getColumn(), DuckDBParquetInputMeta.valueMeta( f, origin ) ) );
    }
    return out;
  }

  @Override
  public void getFields( RowMetaInterface row, String origin, RowMetaInterface[] info, StepMeta nextStep,
                         VariableSpace space, Repository repository, IMetaStore metaStore )
    throws KettleStepException {
    try {
      DuckDBParquetInputField[] out = effectiveFields( row.isEmpty() ? null : row.clone(), space );
      row.clear(); // the query result replaces the incoming layout
      for ( DuckDBParquetInputField f : out ) {
        row.addValueMeta( DuckDBParquetInputMeta.valueMeta( f, origin ) );
      }
    } catch ( KettleException e ) {
      throw new KettleStepException( e.getMessage(), e );
    }
  }

  @Override
  public String getXML() {
    StringBuilder xml = new StringBuilder( 512 );
    xml.append( "    " ).append( XMLHandler.addTagValue( "sql", sql ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "replace_variables", replaceVariables ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "input_table", inputTable ) );
    xml.append( "    " ).append( XMLHandler.addTagValue( "memory_limit", memoryLimit ) );
    if ( !Const.isEmpty( builderModel ) ) {
      xml.append( "    " ).append( XMLHandler.addTagValue( "builder_model", builderModel ) );
      xml.append( "    " ).append( XMLHandler.addTagValue( "builder_sql", builderSql ) );
    }
    xml.append( "    <fields>" ).append( Const.CR );
    for ( DuckDBParquetInputField f : fields ) {
      xml.append( "      <field>" )
        .append( XMLHandler.addTagValue( "column", f.getColumn(), false ) )
        .append( XMLHandler.addTagValue( "name", f.getName(), false ) )
        .append( XMLHandler.addTagValue( "type", f.getTypeDesc(), false ) )
        .append( XMLHandler.addTagValue( "format", f.getFormat(), false ) )
        .append( XMLHandler.addTagValue( "length", f.getLength(), false ) )
        .append( XMLHandler.addTagValue( "precision", f.getPrecision(), false ) )
        .append( "</field>" ).append( Const.CR );
    }
    xml.append( "    </fields>" ).append( Const.CR );
    return xml.toString();
  }

  @Override
  public void loadXML( Node stepnode, List<DatabaseMeta> databases, IMetaStore metaStore )
    throws KettleXMLException {
    try {
      sql = XMLHandler.getTagValue( stepnode, "sql" );
      replaceVariables = !"N".equalsIgnoreCase( XMLHandler.getTagValue( stepnode, "replace_variables" ) );
      inputTable = XMLHandler.getTagValue( stepnode, "input_table" );
      memoryLimit = XMLHandler.getTagValue( stepnode, "memory_limit" );
      builderModel = XMLHandler.getTagValue( stepnode, "builder_model" );
      builderSql = XMLHandler.getTagValue( stepnode, "builder_sql" );
      Node fieldsNode = XMLHandler.getSubNode( stepnode, "fields" );
      int count = XMLHandler.countNodes( fieldsNode, "field" );
      fields = new DuckDBParquetInputField[ count ];
      for ( int i = 0; i < count; i++ ) {
        Node n = XMLHandler.getSubNodeByNr( fieldsNode, "field", i );
        DuckDBParquetInputField f = new DuckDBParquetInputField();
        f.setColumn( XMLHandler.getTagValue( n, "column" ) );
        f.setName( XMLHandler.getTagValue( n, "name" ) );
        f.setTypeDesc( XMLHandler.getTagValue( n, "type" ) );
        f.setFormat( XMLHandler.getTagValue( n, "format" ) );
        f.setLength( Const.toInt( XMLHandler.getTagValue( n, "length" ), -1 ) );
        f.setPrecision( Const.toInt( XMLHandler.getTagValue( n, "precision" ), -1 ) );
        fields[ i ] = f;
      }
    } catch ( Exception e ) {
      throw new KettleXMLException( "Unable to load the DuckDB SQL step from XML", e );
    }
  }

  @Override
  public void saveRep( Repository rep, IMetaStore metaStore, ObjectId transformationId, ObjectId stepId )
    throws KettleException {
    rep.saveStepAttribute( transformationId, stepId, "sql", sql );
    rep.saveStepAttribute( transformationId, stepId, "replace_variables", replaceVariables );
    rep.saveStepAttribute( transformationId, stepId, "input_table", inputTable );
    rep.saveStepAttribute( transformationId, stepId, "memory_limit", memoryLimit );
    rep.saveStepAttribute( transformationId, stepId, "builder_model", builderModel );
    rep.saveStepAttribute( transformationId, stepId, "builder_sql", builderSql );
    for ( int i = 0; i < fields.length; i++ ) {
      rep.saveStepAttribute( transformationId, stepId, i, "field_column", fields[ i ].getColumn() );
      rep.saveStepAttribute( transformationId, stepId, i, "field_name", fields[ i ].getName() );
      rep.saveStepAttribute( transformationId, stepId, i, "field_type", fields[ i ].getTypeDesc() );
      rep.saveStepAttribute( transformationId, stepId, i, "field_format", fields[ i ].getFormat() );
      rep.saveStepAttribute( transformationId, stepId, i, "field_length", fields[ i ].getLength() );
      rep.saveStepAttribute( transformationId, stepId, i, "field_precision", fields[ i ].getPrecision() );
    }
  }

  @Override
  public void readRep( Repository rep, IMetaStore metaStore, ObjectId stepId, List<DatabaseMeta> databases )
    throws KettleException {
    sql = rep.getStepAttributeString( stepId, "sql" );
    replaceVariables = rep.getStepAttributeBoolean( stepId, 0, "replace_variables", true );
    inputTable = rep.getStepAttributeString( stepId, "input_table" );
    memoryLimit = rep.getStepAttributeString( stepId, "memory_limit" );
    builderModel = rep.getStepAttributeString( stepId, "builder_model" );
    builderSql = rep.getStepAttributeString( stepId, "builder_sql" );
    int count = rep.countNrStepAttributes( stepId, "field_column" );
    fields = new DuckDBParquetInputField[ count ];
    for ( int i = 0; i < count; i++ ) {
      DuckDBParquetInputField f = new DuckDBParquetInputField();
      f.setColumn( rep.getStepAttributeString( stepId, i, "field_column" ) );
      f.setName( rep.getStepAttributeString( stepId, i, "field_name" ) );
      f.setTypeDesc( rep.getStepAttributeString( stepId, i, "field_type" ) );
      f.setFormat( rep.getStepAttributeString( stepId, i, "field_format" ) );
      f.setLength( (int) rep.getStepAttributeInteger( stepId, i, "field_length" ) );
      f.setPrecision( (int) rep.getStepAttributeInteger( stepId, i, "field_precision" ) );
      fields[ i ] = f;
    }
  }

  @Override
  public void check( List<CheckResultInterface> remarks, TransMeta transMeta, StepMeta stepMeta,
                     RowMetaInterface prev, String[] input, String[] output, RowMetaInterface info,
                     VariableSpace space, Repository repository, IMetaStore metaStore ) {
    if ( Const.isEmpty( sql ) ) {
      remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_ERROR,
        BaseMessages.getString( PKG, "DuckDBSql.Check.NoSql" ), stepMeta ) );
      return;
    }
    try {
      describe( prev, space );
      remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_OK,
        BaseMessages.getString( PKG, "DuckDBSql.Check.SqlOk" ), stepMeta ) );
    } catch ( KettleException e ) {
      remarks.add( new CheckResult( CheckResultInterface.TYPE_RESULT_ERROR, e.getSuperMessage(), stepMeta ) );
    }
  }

  @Override
  public StepInterface getStep( StepMeta stepMeta, StepDataInterface data, int copyNr, TransMeta transMeta,
                                Trans trans ) {
    return new DuckDBSql( stepMeta, data, copyNr, transMeta, trans );
  }

  @Override
  public StepDataInterface getStepData() {
    return new DuckDBSqlData();
  }

  @Override
  public String getDialogClassName() {
    return "com.crosswalkdata.di.ui.trans.steps.duckdbsql.DuckDBSqlDialog";
  }

  public String getSql() {
    return sql;
  }

  public void setSql( String sql ) {
    this.sql = sql;
  }

  public boolean isReplaceVariables() {
    return replaceVariables;
  }

  public void setReplaceVariables( boolean replaceVariables ) {
    this.replaceVariables = replaceVariables;
  }

  public String getInputTable() {
    return inputTable;
  }

  public void setInputTable( String inputTable ) {
    this.inputTable = inputTable;
  }

  public String getMemoryLimit() {
    return memoryLimit;
  }

  public void setMemoryLimit( String memoryLimit ) {
    this.memoryLimit = memoryLimit;
  }

  public String getBuilderModel() {
    return builderModel;
  }

  public void setBuilderModel( String builderModel ) {
    this.builderModel = builderModel;
  }

  public String getBuilderSql() {
    return builderSql;
  }

  public void setBuilderSql( String builderSql ) {
    this.builderSql = builderSql;
  }

  public DuckDBParquetInputField[] getFields() {
    return fields;
  }

  public void setFields( DuckDBParquetInputField[] fields ) {
    this.fields = fields == null ? new DuckDBParquetInputField[ 0 ] : fields;
  }

  /** The PDI layout a configured field produces (used by the dialog). */
  public static ValueMetaInterface fieldMeta( DuckDBParquetInputField f, String origin ) throws KettlePluginException {
    return DuckDBParquetInputMeta.valueMeta( f, origin );
  }
}
