package com.crosswalkdata.di.ui.trans.steps.duckdbsql;

import com.crosswalkdata.di.trans.steps.duckdbsql.DuckDBSqlMeta;
import com.crosswalkdata.di.trans.steps.duckdbsql.builder.QueryModel;
import com.crosswalkdata.di.trans.steps.duckdbsql.builder.QueryModelXml;
import com.crosswalkdata.di.trans.steps.parquet.input.DuckDBParquetInputField;
import com.crosswalkdata.di.trans.steps.parquet.util.PluginLicense;
import com.crosswalkdata.di.ui.trans.steps.parquet.util.FormRows;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.ModifyListener;
import org.eclipse.swt.events.ShellAdapter;
import org.eclipse.swt.events.ShellEvent;
import org.eclipse.swt.layout.FormAttachment;
import org.eclipse.swt.layout.FormData;
import org.eclipse.swt.layout.FormLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.MessageBox;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaFactory;
import org.pentaho.di.i18n.BaseMessages;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.di.trans.TransPreviewFactory;
import org.pentaho.di.trans.step.BaseStepMeta;
import org.pentaho.di.trans.step.StepDialogInterface;
import org.pentaho.di.ui.core.PropsUI;
import org.pentaho.di.ui.core.dialog.EnterNumberDialog;
import org.pentaho.di.ui.core.dialog.EnterTextDialog;
import org.pentaho.di.ui.core.dialog.ErrorDialog;
import org.pentaho.di.ui.core.dialog.PreviewRowsDialog;
import org.pentaho.di.ui.core.widget.ColumnInfo;
import org.pentaho.di.ui.core.widget.TableView;
import org.pentaho.di.ui.core.widget.TextVar;
import org.pentaho.di.ui.trans.dialog.TransPreviewProgressDialog;
import org.pentaho.di.ui.trans.step.BaseStepDialog;

import java.util.ArrayList;
import java.util.List;

/** Settings dialog of the "DuckDB SQL" step. */
public class DuckDBSqlDialog extends BaseStepDialog implements StepDialogInterface {

  private static final Class<?> PKG = DuckDBSqlMeta.class;

  private final DuckDBSqlMeta input;
  private Text wSql;
  private Button wReplaceVariables;
  private TextVar wInputTable;
  private TextVar wMemoryLimit;
  private TableView wFields;
  /** The builder's saved model and the SQL it generated (kept with the step on OK). */
  private String builderModel;
  private String builderSql;

  public DuckDBSqlDialog( Shell parent, Object in, TransMeta transMeta, String stepname ) {
    super( parent, (BaseStepMeta) in, transMeta, stepname );
    input = (DuckDBSqlMeta) in;
  }

  private static String msg( String key ) {
    return BaseMessages.getString( PKG, key );
  }

  @Override
  public String open() {
    Shell parent = getParent();
    Display display = parent.getDisplay();
    shell = new Shell( parent, SWT.DIALOG_TRIM | SWT.RESIZE | SWT.MIN | SWT.MAX );
    props.setLook( shell );
    setShellImage( shell, input );
    ModifyListener lsMod = e -> input.setChanged();
    changed = input.hasChanged();
    FormLayout layout = new FormLayout();
    layout.marginWidth = Const.FORM_MARGIN;
    layout.marginHeight = Const.FORM_MARGIN;
    shell.setLayout( layout );
    shell.setText( msg( "DuckDBSqlDialog.Shell.Title" ) );
    int margin = Const.MARGIN;

    FormRows rows = new FormRows( shell, props, null );
    wStepname = rows.row( msg( "System.Label.StepName" ), new Text( shell, SWT.SINGLE | SWT.LEFT | SWT.BORDER ) );
    wStepname.setText( stepname );
    wStepname.addModifyListener( lsMod );
    wInputTable = rows.row( msg( "DuckDBSqlDialog.InputTable.Label" ),
      new TextVar( transMeta, shell, SWT.SINGLE | SWT.LEFT | SWT.BORDER ) );
    wMemoryLimit = rows.row( msg( "DuckDBSqlDialog.MemoryLimit.Label" ),
      new TextVar( transMeta, shell, SWT.SINGLE | SWT.LEFT | SWT.BORDER ) );
    wMemoryLimit.setToolTipText( msg( "DuckDBSqlDialog.MemoryLimit.Tooltip" ) );
    wReplaceVariables = rows.check( msg( "DuckDBSqlDialog.ReplaceVariables.Label" ) );
    wInputTable.addModifyListener( lsMod );
    wMemoryLimit.addModifyListener( lsMod );
    wReplaceVariables.addListener( SWT.Selection, e -> input.setChanged() );

    Label wlSql = new Label( shell, SWT.LEFT );
    wlSql.setText( msg( "DuckDBSqlDialog.Sql.Label" ) );
    props.setLook( wlSql );
    FormData fdlSql = new FormData();
    fdlSql.left = new FormAttachment( 0, 0 );
    fdlSql.top = new FormAttachment( rows.last(), margin * 2 );
    wlSql.setLayoutData( fdlSql );

    Button wBuild = new Button( shell, SWT.PUSH );
    wBuild.setText( msg( "DuckDBSqlDialog.Build.Button" ) );
    wBuild.setToolTipText( msg( "DuckDBSqlDialog.Build.Tooltip" ) );
    props.setLook( wBuild );
    FormData fdBuild = new FormData();
    fdBuild.left = new FormAttachment( wlSql, margin * 2 );
    fdBuild.top = new FormAttachment( rows.last(), margin );
    wBuild.setLayoutData( fdBuild );
    wBuild.addListener( SWT.Selection, e -> buildQuery() );

    Label wHelp = new Label( shell, SWT.LEFT | SWT.WRAP );
    wHelp.setText( msg( "DuckDBSqlDialog.Sql.Help" ) );
    props.setLook( wHelp );
    FormData fdHelp = new FormData();
    fdHelp.left = new FormAttachment( 0, 0 );
    fdHelp.right = new FormAttachment( 100, 0 );
    fdHelp.top = new FormAttachment( wlSql, margin );
    wHelp.setLayoutData( fdHelp );

    wSql = new Text( shell, SWT.MULTI | SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL );
    props.setLook( wSql, PropsUI.WIDGET_STYLE_FIXED );
    wSql.addModifyListener( lsMod );
    FormData fdSql = new FormData();
    fdSql.left = new FormAttachment( 0, 0 );
    fdSql.right = new FormAttachment( 100, 0 );
    fdSql.top = new FormAttachment( wHelp, margin );
    fdSql.bottom = new FormAttachment( 55, 0 );
    wSql.setLayoutData( fdSql );

    wOK = new Button( shell, SWT.PUSH );
    wOK.setText( msg( "System.Button.OK" ) );
    wGet = new Button( shell, SWT.PUSH );
    wGet.setText( msg( "System.Button.GetFields" ) );
    wPreview = new Button( shell, SWT.PUSH );
    wPreview.setText( msg( "System.Button.Preview" ) );
    wCancel = new Button( shell, SWT.PUSH );
    wCancel.setText( msg( "System.Button.Cancel" ) );
    setButtonPositions( new Button[] { wOK, wGet, wPreview, wCancel }, margin, null );

    Label wlFields = new Label( shell, SWT.LEFT );
    wlFields.setText( msg( "DuckDBSqlDialog.Fields.Label" ) );
    props.setLook( wlFields );
    FormData fdlFields = new FormData();
    fdlFields.left = new FormAttachment( 0, 0 );
    fdlFields.top = new FormAttachment( wSql, margin * 2 );
    wlFields.setLayoutData( fdlFields );

    ColumnInfo[] columns = {
      new ColumnInfo( msg( "DuckDBSqlDialog.Fields.Column" ), ColumnInfo.COLUMN_TYPE_TEXT, false ),
      new ColumnInfo( msg( "DuckDBSqlDialog.Fields.Name" ), ColumnInfo.COLUMN_TYPE_TEXT, false ),
      new ColumnInfo( msg( "DuckDBSqlDialog.Fields.Type" ), ColumnInfo.COLUMN_TYPE_CCOMBO,
        ValueMetaFactory.getValueMetaNames(), true ),
      new ColumnInfo( msg( "DuckDBSqlDialog.Fields.Format" ), ColumnInfo.COLUMN_TYPE_FORMAT, 3 ),
      new ColumnInfo( msg( "DuckDBSqlDialog.Fields.Length" ), ColumnInfo.COLUMN_TYPE_TEXT, false ),
      new ColumnInfo( msg( "DuckDBSqlDialog.Fields.Precision" ), ColumnInfo.COLUMN_TYPE_TEXT, false ) };
    wFields = new TableView( transMeta, shell, SWT.BORDER | SWT.FULL_SELECTION | SWT.MULTI, columns,
      input.getFields().length, lsMod, props );
    FormData fdFields = new FormData();
    fdFields.left = new FormAttachment( 0, 0 );
    fdFields.right = new FormAttachment( 100, 0 );
    fdFields.top = new FormAttachment( wlFields, margin );
    fdFields.bottom = new FormAttachment( wOK, -margin * 2 );
    wFields.setLayoutData( fdFields );

    wOK.addListener( SWT.Selection, e -> ok() );
    wGet.addListener( SWT.Selection, e -> getFields() );
    wPreview.addListener( SWT.Selection, e -> preview() );
    wCancel.addListener( SWT.Selection, e -> cancel() );
    shell.addShellListener( new ShellAdapter() {
      @Override
      public void shellClosed( ShellEvent e ) {
        cancel();
      }
    } );

    populate();
    setSize();
    input.setChanged( changed );
    shell.open();
    while ( !shell.isDisposed() ) {
      if ( !display.readAndDispatch() ) {
        display.sleep();
      }
    }
    return stepname;
  }

  private void populate() {
    wStepname.selectAll();
    wSql.setText( Const.NVL( input.getSql(), "" ) );
    wReplaceVariables.setSelection( input.isReplaceVariables() );
    wInputTable.setText( Const.NVL( input.getInputTable(), "" ) );
    wMemoryLimit.setText( Const.NVL( input.getMemoryLimit(), "" ) );
    builderModel = input.getBuilderModel();
    builderSql = input.getBuilderSql();
    showFields( input.getFields() );
  }

  private void showFields( DuckDBParquetInputField[] fields ) {
    wFields.removeAll();
    for ( DuckDBParquetInputField f : fields ) {
      wFields.add( Const.NVL( f.getColumn(), "" ), Const.NVL( f.getName(), "" ), f.getTypeDesc(),
        Const.NVL( f.getFormat(), "" ), f.getLength() < 0 ? "" : String.valueOf( f.getLength() ),
        f.getPrecision() < 0 ? "" : String.valueOf( f.getPrecision() ) );
    }
    wFields.removeEmptyRows();
    wFields.setRowNums();
    wFields.optWidth( true );
  }

  private void getInfo( DuckDBSqlMeta meta ) {
    meta.setSql( wSql.getText() );
    meta.setReplaceVariables( wReplaceVariables.getSelection() );
    meta.setInputTable( wInputTable.getText() );
    meta.setMemoryLimit( wMemoryLimit.getText() );
    meta.setBuilderModel( builderModel );
    meta.setBuilderSql( builderSql );
    List<DuckDBParquetInputField> fields = new ArrayList<>();
    for ( int i = 0; i < wFields.nrNonEmpty(); i++ ) {
      TableItem item = wFields.getNonEmpty( i );
      DuckDBParquetInputField f = new DuckDBParquetInputField();
      f.setColumn( item.getText( 1 ) );
      f.setName( item.getText( 2 ) );
      f.setTypeDesc( item.getText( 3 ) );
      f.setFormat( item.getText( 4 ) );
      f.setLength( Const.toInt( item.getText( 5 ), -1 ) );
      f.setPrecision( Const.toInt( item.getText( 6 ), -1 ) );
      fields.add( f );
    }
    meta.setFields( fields.toArray( new DuckDBParquetInputField[ 0 ] ) );
  }

  /**
   * Opens the visual query builder where it was left; its SQL replaces the editor's and the output fields are re-read.
   * When the SQL was written or changed by hand, asks first, because choosing Use SQL replaces it.
   */
  private void buildQuery() {
    try {
      // The builder reads files to list their columns, so it needs the license like running the step.
      PluginLicense.require( wStepname.getText() );
    } catch ( Exception e ) {
      new ErrorDialog( shell, msg( "DuckDBSqlDialog.Shell.Title" ), e.getMessage(), e );
      return;
    }
    QueryModel saved = QueryModelXml.parse( builderModel );
    String current = normalise( wSql.getText() );
    String warning = null;
    if ( saved != null && !current.equals( normalise( builderSql ) ) ) {
      warning = "DuckDBSqlDialog.Builder.EditedSql";
    } else if ( saved == null && !current.isEmpty() && !current.equals( normalise( new DuckDBSqlMeta().defaultSql() ) ) ) {
      warning = "DuckDBSqlDialog.Builder.HandWrittenSql";
    }
    if ( warning != null ) {
      MessageBox box = new MessageBox( shell, SWT.OK | SWT.CANCEL | SWT.ICON_WARNING );
      box.setText( msg( "DuckDBSqlDialog.Builder.Title" ) );
      box.setMessage( msg( warning ) );
      if ( box.open() != SWT.OK ) {
        return;
      }
    }
    RowMetaInterface incoming = null;
    try {
      incoming = transMeta.getPrevStepFields( stepname );
    } catch ( Exception e ) {
      logError( "Unable to read the incoming fields", e );
    }
    String table = Const.isEmpty( wInputTable.getText() ) ? "input" : transMeta.environmentSubstitute( wInputTable.getText() );
    // the saved step name: the builder finds the steps before this one to sample their rows
    QueryBuilderDialog builder = new QueryBuilderDialog( shell, transMeta, stepname, incoming, table, saved );
    String sql = builder.open();
    if ( sql != null ) {
      builderModel = QueryModelXml.toXml( builder.model() );
      builderSql = sql;
      wSql.setText( sql );
      wFields.removeAll();
      wFields.removeEmptyRows();
      input.setChanged();
      getFields();
    }
  }

  /** SQL compared for hand edits: line endings (SWT uses CRLF on Windows) and surrounding space don't count. */
  private static String normalise( String sql ) {
    return sql == null ? "" : sql.replace( "\r\n", "\n" ).trim();
  }

  /** Describes the query (with an empty table holding the incoming layout) and lists its result columns. */
  private void getFields() {
    DuckDBSqlMeta meta = new DuckDBSqlMeta();
    getInfo( meta );
    meta.setFields( null );
    try {
      // Describing the query reads files with the plugin, so it needs the license like running the step.
      PluginLicense.require( wStepname.getText() );
      showFields( meta.effectiveFields( transMeta.getPrevStepFields( stepname ), transMeta ) );
      input.setChanged();
    } catch ( Exception e ) {
      new ErrorDialog( shell, msg( "DuckDBSqlDialog.Shell.Title" ), msg( "DuckDBSqlDialog.GetFields.Error" ), e );
    }
  }

  private void preview() {
    DuckDBSqlMeta meta = new DuckDBSqlMeta();
    getInfo( meta );
    TransMeta previewMeta = TransPreviewFactory.generatePreviewTransformation( transMeta, meta, wStepname.getText() );
    EnterNumberDialog numberDialog = new EnterNumberDialog( shell, props.getDefaultPreviewSize(),
      msg( "System.Button.Preview" ), msg( "System.Button.Preview" ) );
    int size = numberDialog.open();
    if ( size <= 0 ) {
      return;
    }
    TransPreviewProgressDialog progress = new TransPreviewProgressDialog( shell, previewMeta,
      new String[] { wStepname.getText() }, new int[] { size } );
    progress.open();
    Trans trans = progress.getTrans();
    String logging = progress.getLoggingText();
    if ( progress.isCancelled() ) {
      return;
    }
    if ( trans.getResult() != null && trans.getResult().getNrErrors() > 0 ) {
      EnterTextDialog errors = new EnterTextDialog( shell, msg( "System.Dialog.PreviewError.Title" ),
        msg( "System.Dialog.PreviewError.Message" ), logging, true );
      errors.setReadOnly();
      errors.open();
      return;
    }
    new PreviewRowsDialog( shell, transMeta, SWT.NONE, wStepname.getText(),
      progress.getPreviewRowsMeta( wStepname.getText() ), progress.getPreviewRows( wStepname.getText() ),
      logging ).open();
  }

  private void ok() {
    if ( Const.isEmpty( wStepname.getText() ) ) {
      return;
    }
    stepname = wStepname.getText();
    getInfo( input );
    input.setChanged();
    dispose();
  }

  private void cancel() {
    stepname = null;
    input.setChanged( changed );
    dispose();
  }
}
