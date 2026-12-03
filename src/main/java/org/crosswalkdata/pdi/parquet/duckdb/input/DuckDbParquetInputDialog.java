package org.crosswalkdata.pdi.parquet.duckdb.input;

import org.crosswalkdata.pdi.parquet.duckdb.core.DuckDb;
import org.crosswalkdata.pdi.parquet.duckdb.core.ParquetColumn;
import org.crosswalkdata.pdi.parquet.duckdb.core.ParquetSources;
import org.crosswalkdata.pdi.parquet.duckdb.core.ParquetTypes;
import org.crosswalkdata.pdi.parquet.duckdb.ui.FormRows;
import org.eclipse.swt.SWT;
import org.eclipse.swt.events.ModifyListener;
import org.eclipse.swt.events.ShellAdapter;
import org.eclipse.swt.events.ShellEvent;
import org.eclipse.swt.layout.FormAttachment;
import org.eclipse.swt.layout.FormData;
import org.eclipse.swt.layout.FormLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.DirectoryDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.logging.LogChannel;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaFactory;
import org.pentaho.di.i18n.BaseMessages;
import org.pentaho.di.trans.Trans;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.di.trans.TransPreviewFactory;
import org.pentaho.di.trans.step.BaseStepMeta;
import org.pentaho.di.trans.step.StepDialogInterface;
import org.pentaho.di.ui.core.dialog.EnterNumberDialog;
import org.pentaho.di.ui.core.dialog.EnterTextDialog;
import org.pentaho.di.ui.core.dialog.ErrorDialog;
import org.pentaho.di.ui.core.dialog.PreviewRowsDialog;
import org.pentaho.di.ui.core.widget.ColumnInfo;
import org.pentaho.di.ui.core.widget.TableView;
import org.pentaho.di.ui.core.widget.TextVar;
import org.pentaho.di.ui.trans.dialog.TransPreviewProgressDialog;
import org.pentaho.di.ui.trans.step.BaseStepDialog;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Settings dialog of the "Parquet Input (DuckDB)" step. */
public class DuckDbParquetInputDialog extends BaseStepDialog implements StepDialogInterface {

  private static final Class<?> PKG = DuckDbParquetInputMeta.class;

  private final DuckDbParquetInputMeta input;

  private TableView wFiles;
  private Button wUnionByName;
  private Button wHivePartitioning;
  private Button wAllowMissing;
  private Button wIncludeFilename;
  private TextVar wFilenameField;
  private TextVar wRowLimit;
  private TextVar wMemoryLimit;
  private TableView wFields;

  public DuckDbParquetInputDialog( Shell parent, Object in, TransMeta transMeta, String stepname ) {
    super( parent, (BaseStepMeta) in, transMeta, stepname );
    input = (DuckDbParquetInputMeta) in;
  }

  private static String msg( String key, Object... args ) {
    return BaseMessages.getString( PKG, key, args );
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
    shell.setText( msg( "DuckDbParquetInputDialog.Shell.Title" ) );
    int margin = Const.MARGIN;

    FormRows rows = new FormRows( shell, props, null );
    wStepname = rows.row( msg( "System.Label.StepName" ), new Text( shell, SWT.SINGLE | SWT.LEFT | SWT.BORDER ) );
    wStepname.setText( stepname );
    wStepname.addModifyListener( lsMod );

    // Files
    Label wlFiles = new Label( shell, SWT.LEFT );
    wlFiles.setText( msg( "DuckDbParquetInputDialog.Files.Label" ) );
    props.setLook( wlFiles );
    FormData fdlFiles = new FormData();
    fdlFiles.left = new FormAttachment( 0, 0 );
    fdlFiles.top = new FormAttachment( wStepname, margin * 2 );
    wlFiles.setLayoutData( fdlFiles );

    Button wAddFile = new Button( shell, SWT.PUSH );
    wAddFile.setText( msg( "DuckDbParquetInputDialog.AddFile.Button" ) );
    props.setLook( wAddFile );
    FormData fdAddFile = new FormData();
    fdAddFile.right = new FormAttachment( 100, 0 );
    fdAddFile.top = new FormAttachment( wlFiles, margin );
    wAddFile.setLayoutData( fdAddFile );

    Button wAddFolder = new Button( shell, SWT.PUSH );
    wAddFolder.setText( msg( "DuckDbParquetInputDialog.AddFolder.Button" ) );
    props.setLook( wAddFolder );
    FormData fdAddFolder = new FormData();
    fdAddFolder.right = new FormAttachment( 100, 0 );
    fdAddFolder.left = new FormAttachment( wAddFile, 0, SWT.LEFT );
    fdAddFolder.top = new FormAttachment( wAddFile, margin );
    wAddFolder.setLayoutData( fdAddFolder );

    ColumnInfo fileColumn = new ColumnInfo( msg( "DuckDbParquetInputDialog.Files.Column" ),
      ColumnInfo.COLUMN_TYPE_TEXT, false );
    fileColumn.setUsingVariables( true );
    fileColumn.setToolTip( msg( "DuckDbParquetInputDialog.Files.Tooltip" ) );
    wFiles = new TableView( transMeta, shell, SWT.BORDER | SWT.FULL_SELECTION | SWT.MULTI,
      new ColumnInfo[] { fileColumn }, Math.max( 1, input.getFileNames().length ), lsMod, props );
    FormData fdFiles = new FormData();
    fdFiles.left = new FormAttachment( 0, 0 );
    fdFiles.top = new FormAttachment( wlFiles, margin );
    fdFiles.right = new FormAttachment( wAddFile, -margin );
    fdFiles.height = 90;
    wFiles.setLayoutData( fdFiles );

    wAddFile.addListener( SWT.Selection, e -> addFiles() );
    wAddFolder.addListener( SWT.Selection, e -> addFolder() );

    // Options
    rows = new FormRows( shell, props, wFiles );
    wUnionByName = rows.check( msg( "DuckDbParquetInputDialog.UnionByName.Label" ) );
    wUnionByName.setToolTipText( msg( "DuckDbParquetInputDialog.UnionByName.Tooltip" ) );
    wHivePartitioning = rows.check( msg( "DuckDbParquetInputDialog.HivePartitioning.Label" ) );
    wHivePartitioning.setToolTipText( msg( "DuckDbParquetInputDialog.HivePartitioning.Tooltip" ) );
    wAllowMissing = rows.check( msg( "DuckDbParquetInputDialog.AllowMissing.Label" ) );
    wIncludeFilename = rows.check( msg( "DuckDbParquetInputDialog.IncludeFilename.Label" ) );
    wFilenameField = rows.row( msg( "DuckDbParquetInputDialog.FilenameField.Label" ),
      new TextVar( transMeta, shell, SWT.SINGLE | SWT.LEFT | SWT.BORDER ) );
    wRowLimit = rows.row( msg( "DuckDbParquetInputDialog.RowLimit.Label" ),
      new TextVar( transMeta, shell, SWT.SINGLE | SWT.LEFT | SWT.BORDER ) );
    wMemoryLimit = rows.row( msg( "DuckDbParquetInputDialog.MemoryLimit.Label" ),
      new TextVar( transMeta, shell, SWT.SINGLE | SWT.LEFT | SWT.BORDER ) );
    wMemoryLimit.setToolTipText( msg( "DuckDbParquetInputDialog.MemoryLimit.Tooltip" ) );
    for ( Button b : new Button[] { wUnionByName, wHivePartitioning, wAllowMissing, wIncludeFilename } ) {
      b.addListener( SWT.Selection, e -> input.setChanged() );
    }
    wIncludeFilename.addListener( SWT.Selection, e -> wFilenameField.setEnabled( wIncludeFilename.getSelection() ) );
    wFilenameField.addModifyListener( lsMod );
    wRowLimit.addModifyListener( lsMod );
    wMemoryLimit.addModifyListener( lsMod );

    // Buttons
    wOK = new Button( shell, SWT.PUSH );
    wOK.setText( msg( "System.Button.OK" ) );
    wGet = new Button( shell, SWT.PUSH );
    wGet.setText( msg( "DuckDbParquetInputDialog.GetFields.Button" ) );
    wPreview = new Button( shell, SWT.PUSH );
    wPreview.setText( msg( "System.Button.Preview" ) );
    wCancel = new Button( shell, SWT.PUSH );
    wCancel.setText( msg( "System.Button.Cancel" ) );
    setButtonPositions( new Button[] { wOK, wGet, wPreview, wCancel }, margin, null );

    // Fields
    Label wlFields = new Label( shell, SWT.LEFT );
    wlFields.setText( msg( "DuckDbParquetInputDialog.Fields.Label" ) );
    props.setLook( wlFields );
    FormData fdlFields = new FormData();
    fdlFields.left = new FormAttachment( 0, 0 );
    fdlFields.top = new FormAttachment( rows.last(), margin * 2 );
    wlFields.setLayoutData( fdlFields );

    ColumnInfo[] fieldColumns = {
      new ColumnInfo( msg( "DuckDbParquetInputDialog.Fields.Column" ), ColumnInfo.COLUMN_TYPE_TEXT, false ),
      new ColumnInfo( msg( "DuckDbParquetInputDialog.Fields.Name" ), ColumnInfo.COLUMN_TYPE_TEXT, false ),
      new ColumnInfo( msg( "DuckDbParquetInputDialog.Fields.Type" ), ColumnInfo.COLUMN_TYPE_CCOMBO,
        ValueMetaFactory.getValueMetaNames(), true ),
      new ColumnInfo( msg( "DuckDbParquetInputDialog.Fields.Format" ), ColumnInfo.COLUMN_TYPE_FORMAT, 3 ),
      new ColumnInfo( msg( "DuckDbParquetInputDialog.Fields.Length" ), ColumnInfo.COLUMN_TYPE_TEXT, false ),
      new ColumnInfo( msg( "DuckDbParquetInputDialog.Fields.Precision" ), ColumnInfo.COLUMN_TYPE_TEXT, false ) };
    fieldColumns[ 0 ].setToolTip( msg( "DuckDbParquetInputDialog.Fields.Column.Tooltip" ) );
    wFields = new TableView( transMeta, shell, SWT.BORDER | SWT.FULL_SELECTION | SWT.MULTI, fieldColumns,
      input.getFields().length, lsMod, props );
    FormData fdFields = new FormData();
    fdFields.left = new FormAttachment( 0, 0 );
    fdFields.top = new FormAttachment( wlFields, margin );
    fdFields.right = new FormAttachment( 100, 0 );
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
    wFiles.removeAll();
    for ( String name : input.getFileNames() ) {
      wFiles.add( Const.NVL( name, "" ) );
    }
    wFiles.removeEmptyRows();
    wFiles.setRowNums();
    wFiles.optWidth( true );

    wUnionByName.setSelection( input.isUnionByName() );
    wHivePartitioning.setSelection( input.isHivePartitioning() );
    wAllowMissing.setSelection( input.isAllowMissingFiles() );
    wIncludeFilename.setSelection( input.isIncludeFilename() );
    wFilenameField.setText( Const.NVL( input.getFilenameField(), "" ) );
    wFilenameField.setEnabled( input.isIncludeFilename() );
    wRowLimit.setText( Const.NVL( input.getRowLimit(), "" ) );
    wMemoryLimit.setText( Const.NVL( input.getMemoryLimit(), "" ) );

    wFields.removeAll();
    for ( DuckDbParquetInputField field : input.getFields() ) {
      wFields.add( Const.NVL( field.getColumn(), "" ), Const.NVL( field.getName(), "" ), field.getTypeDesc(),
        Const.NVL( field.getFormat(), "" ), field.getLength() < 0 ? "" : String.valueOf( field.getLength() ),
        field.getPrecision() < 0 ? "" : String.valueOf( field.getPrecision() ) );
    }
    wFields.removeEmptyRows();
    wFields.setRowNums();
    wFields.optWidth( true );
  }

  /** Copies the dialog contents into {@code meta}. */
  private void getInfo( DuckDbParquetInputMeta meta ) {
    List<String> files = new ArrayList<>();
    for ( int i = 0; i < wFiles.nrNonEmpty(); i++ ) {
      files.add( wFiles.getNonEmpty( i ).getText( 1 ) );
    }
    meta.setFileNames( files.toArray( new String[ 0 ] ) );
    meta.setUnionByName( wUnionByName.getSelection() );
    meta.setHivePartitioning( wHivePartitioning.getSelection() );
    meta.setAllowMissingFiles( wAllowMissing.getSelection() );
    meta.setIncludeFilename( wIncludeFilename.getSelection() );
    meta.setFilenameField( wFilenameField.getText() );
    meta.setRowLimit( wRowLimit.getText() );
    meta.setMemoryLimit( wMemoryLimit.getText() );

    List<DuckDbParquetInputField> fields = new ArrayList<>();
    for ( int i = 0; i < wFields.nrNonEmpty(); i++ ) {
      TableItem item = wFields.getNonEmpty( i );
      DuckDbParquetInputField field = new DuckDbParquetInputField();
      field.setColumn( item.getText( 1 ) );
      field.setName( item.getText( 2 ) );
      field.setTypeDesc( item.getText( 3 ) );
      field.setFormat( item.getText( 4 ) );
      field.setLength( Const.toInt( item.getText( 5 ), -1 ) );
      field.setPrecision( Const.toInt( item.getText( 6 ), -1 ) );
      fields.add( field );
    }
    meta.setFields( fields.toArray( new DuckDbParquetInputField[ 0 ] ) );
  }

  private void addFiles() {
    FileDialog dialog = new FileDialog( shell, SWT.OPEN | SWT.MULTI );
    dialog.setFilterExtensions( new String[] { "*.parquet;*.PARQUET", "*" } );
    dialog.setFilterNames( new String[] { msg( "DuckDbParquetInputDialog.FileType.Parquet" ),
      msg( "DuckDbParquetInputDialog.FileType.All" ) } );
    if ( dialog.open() == null ) {
      return;
    }
    for ( String name : dialog.getFileNames() ) {
      wFiles.add( dialog.getFilterPath() + java.io.File.separator + name );
    }
    filesChanged();
  }

  private void addFolder() {
    DirectoryDialog dialog = new DirectoryDialog( shell, SWT.OPEN );
    String folder = dialog.open();
    if ( folder != null ) {
      wFiles.add( folder );
      filesChanged();
    }
  }

  private void filesChanged() {
    wFiles.removeEmptyRows();
    wFiles.setRowNums();
    wFiles.optWidth( true );
    input.setChanged();
  }

  /** Reads the schema of the configured files and adds the columns not yet listed. */
  private void getFields() {
    DuckDbParquetInputMeta meta = new DuckDbParquetInputMeta();
    getInfo( meta );
    List<ParquetColumn> columns;
    try ( Connection duckDb = DuckDb.open( null, transMeta.environmentSubstitute( meta.getMemoryLimit() ) );
          ParquetSources sources = ParquetSources.resolve( meta.getFileNames(), transMeta, duckDb, false,
            new LogChannel( msg( "DuckDbParquetInput.Name" ) ) ) ) {
      columns = ParquetColumn.describe( duckDb, sources.paths(), meta.isUnionByName(), meta.isHivePartitioning() );
    } catch ( Exception e ) {
      new ErrorDialog( shell, msg( "DuckDbParquetInputDialog.GetFields.Error.Title" ),
        msg( "DuckDbParquetInputDialog.GetFields.Error.Message" ), e );
      return;
    }
    Set<String> existing = new HashSet<>();
    for ( int i = 0; i < wFields.nrNonEmpty(); i++ ) {
      existing.add( wFields.getNonEmpty( i ).getText( 1 ) );
    }
    for ( ParquetColumn column : columns ) {
      if ( existing.contains( column.getName() ) ) {
        continue;
      }
      int type = ParquetTypes.suggestedKettleType( column.getType() );
      int precision = ParquetTypes.decimalPrecision( column.getType() );
      int scale = ParquetTypes.decimalScale( column.getType() );
      String format = type == ValueMetaInterface.TYPE_TIMESTAMP ? "yyyy-MM-dd HH:mm:ss.SSS"
        : type == ValueMetaInterface.TYPE_DATE ? "yyyy-MM-dd" : "";
      wFields.add( column.getName(), column.getName(), ValueMetaFactory.getValueMetaName( type ), format,
        precision > 0 ? String.valueOf( precision ) : "", scale >= 0 ? String.valueOf( scale ) : "" );
    }
    wFields.removeEmptyRows();
    wFields.setRowNums();
    wFields.optWidth( true );
    input.setChanged();
  }

  private void preview() {
    DuckDbParquetInputMeta meta = new DuckDbParquetInputMeta();
    getInfo( meta );
    TransMeta previewMeta =
      TransPreviewFactory.generatePreviewTransformation( transMeta, meta, wStepname.getText() );
    EnterNumberDialog numberDialog = new EnterNumberDialog( shell, props.getDefaultPreviewSize(),
      msg( "DuckDbParquetInputDialog.Preview.Title" ), msg( "DuckDbParquetInputDialog.Preview.Message" ) );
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
