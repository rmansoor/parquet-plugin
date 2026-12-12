package com.crosswalkdata.di.ui.trans.steps.parquet.output;

import com.crosswalkdata.di.trans.steps.parquet.output.DuckDBParquetOutputField;
import com.crosswalkdata.di.trans.steps.parquet.output.DuckDBParquetOutputMeta;

import com.crosswalkdata.di.trans.steps.parquet.util.ParquetRowWriter;
import com.crosswalkdata.di.trans.steps.parquet.util.ParquetTypes;
import com.crosswalkdata.di.ui.trans.steps.parquet.util.FormRows;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CCombo;
import org.eclipse.swt.events.ModifyListener;
import org.eclipse.swt.events.ShellAdapter;
import org.eclipse.swt.events.ShellEvent;
import org.eclipse.swt.layout.FormAttachment;
import org.eclipse.swt.layout.FormData;
import org.eclipse.swt.layout.FormLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.i18n.BaseMessages;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.di.trans.step.BaseStepMeta;
import org.pentaho.di.trans.step.StepDialogInterface;
import org.pentaho.di.ui.core.dialog.ErrorDialog;
import org.pentaho.di.ui.core.widget.ColumnInfo;
import org.pentaho.di.ui.core.widget.TableView;
import org.pentaho.di.ui.core.widget.TextVar;
import org.pentaho.di.ui.trans.step.BaseStepDialog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Settings dialog of the "DuckDB Parquet Output" step. */
public class DuckDBParquetOutputDialog extends BaseStepDialog implements StepDialogInterface {

  private static final Class<?> PKG = DuckDBParquetOutputMeta.class;

  private final DuckDBParquetOutputMeta output;

  private TextVar wFilename;
  private TextVar wExtension;
  private Button wOverwrite;
  private Button wCreateParentFolder;
  private Button wIncludeDate;
  private Button wIncludeTime;
  private Button wSpecifyDateFormat;
  private CCombo wDateFormat;
  private Button wAddToResult;
  private CCombo wCompression;
  private TextVar wRowGroupSize;
  private TextVar wMemoryLimit;
  private TableView wFields;
  private ColumnInfo streamFieldColumn;

  public DuckDBParquetOutputDialog( Shell parent, Object in, TransMeta transMeta, String stepname ) {
    super( parent, (BaseStepMeta) in, transMeta, stepname );
    output = (DuckDBParquetOutputMeta) in;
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
    setShellImage( shell, output );
    ModifyListener lsMod = e -> output.setChanged();
    changed = output.hasChanged();

    FormLayout layout = new FormLayout();
    layout.marginWidth = Const.FORM_MARGIN;
    layout.marginHeight = Const.FORM_MARGIN;
    shell.setLayout( layout );
    shell.setText( msg( "DuckDBParquetOutputDialog.Shell.Title" ) );
    int margin = Const.MARGIN;

    FormRows rows = new FormRows( shell, props, null );
    wStepname = rows.row( msg( "System.Label.StepName" ), new Text( shell, SWT.SINGLE | SWT.LEFT | SWT.BORDER ) );
    wStepname.setText( stepname );
    wStepname.addModifyListener( lsMod );

    Button wBrowse = new Button( shell, SWT.PUSH );
    wBrowse.setText( msg( "System.Button.Browse" ) );
    wFilename = rows.row( msg( "DuckDBParquetOutputDialog.Filename.Label" ),
      new TextVar( transMeta, shell, SWT.SINGLE | SWT.LEFT | SWT.BORDER ), wBrowse );
    wBrowse.addListener( SWT.Selection, e -> browse() );
    wExtension = rows.row( msg( "DuckDBParquetOutputDialog.Extension.Label" ),
      new TextVar( transMeta, shell, SWT.SINGLE | SWT.LEFT | SWT.BORDER ) );
    wOverwrite = rows.check( msg( "DuckDBParquetOutputDialog.Overwrite.Label" ) );
    wCreateParentFolder = rows.check( msg( "DuckDBParquetOutputDialog.CreateParentFolder.Label" ) );
    wIncludeDate = rows.check( msg( "DuckDBParquetOutputDialog.IncludeDate.Label" ) );
    wIncludeTime = rows.check( msg( "DuckDBParquetOutputDialog.IncludeTime.Label" ) );
    wSpecifyDateFormat = rows.check( msg( "DuckDBParquetOutputDialog.SpecifyDateFormat.Label" ) );
    wDateFormat = rows.row( msg( "DuckDBParquetOutputDialog.DateFormat.Label" ),
      new CCombo( shell, SWT.BORDER ) );
    wDateFormat.setItems( Const.getDateFormats() );
    wAddToResult = rows.check( msg( "DuckDBParquetOutputDialog.AddToResult.Label" ) );
    wCompression = rows.row( msg( "DuckDBParquetOutputDialog.Compression.Label" ),
      new CCombo( shell, SWT.BORDER | SWT.READ_ONLY ) );
    wCompression.setItems( ParquetRowWriter.COMPRESSIONS );
    wRowGroupSize = rows.row( msg( "DuckDBParquetOutputDialog.RowGroupSize.Label" ),
      new TextVar( transMeta, shell, SWT.SINGLE | SWT.LEFT | SWT.BORDER ) );
    wRowGroupSize.setToolTipText( msg( "DuckDBParquetOutputDialog.RowGroupSize.Tooltip" ) );
    wMemoryLimit = rows.row( msg( "DuckDBParquetOutputDialog.MemoryLimit.Label" ),
      new TextVar( transMeta, shell, SWT.SINGLE | SWT.LEFT | SWT.BORDER ) );
    wMemoryLimit.setToolTipText( msg( "DuckDBParquetOutputDialog.MemoryLimit.Tooltip" ) );

    for ( TextVar t : new TextVar[] { wFilename, wExtension, wRowGroupSize, wMemoryLimit } ) {
      t.addModifyListener( lsMod );
    }
    wDateFormat.addModifyListener( lsMod );
    wCompression.addModifyListener( lsMod );
    for ( Button b : new Button[] { wOverwrite, wCreateParentFolder, wIncludeDate, wIncludeTime, wSpecifyDateFormat,
      wAddToResult } ) {
      b.addListener( SWT.Selection, e -> {
        output.setChanged();
        enableDateOptions();
      } );
    }

    // Buttons
    wOK = new Button( shell, SWT.PUSH );
    wOK.setText( msg( "System.Button.OK" ) );
    wGet = new Button( shell, SWT.PUSH );
    wGet.setText( msg( "System.Button.GetFields" ) );
    wCancel = new Button( shell, SWT.PUSH );
    wCancel.setText( msg( "System.Button.Cancel" ) );
    setButtonPositions( new Button[] { wOK, wGet, wCancel }, margin, null );
    org.eclipse.swt.widgets.Control wLicense = com.crosswalkdata.di.trans.steps.parquet.util.LicenseBanner.above( shell, wOK, margin );

    // Fields
    Label wlFields = new Label( shell, SWT.LEFT );
    wlFields.setText( msg( "DuckDBParquetOutputDialog.Fields.Label" ) );
    props.setLook( wlFields );
    FormData fdlFields = new FormData();
    fdlFields.left = new FormAttachment( 0, 0 );
    fdlFields.top = new FormAttachment( rows.last(), margin * 2 );
    wlFields.setLayoutData( fdlFields );

    String[] types = new String[ ParquetTypes.OUTPUT_TYPES.length + 1 ];
    types[ 0 ] = "";
    System.arraycopy( ParquetTypes.OUTPUT_TYPES, 0, types, 1, ParquetTypes.OUTPUT_TYPES.length );
    streamFieldColumn = new ColumnInfo( msg( "DuckDBParquetOutputDialog.Fields.StreamField" ),
      ColumnInfo.COLUMN_TYPE_CCOMBO, new String[] { "" }, false );
    ColumnInfo[] columns = {
      streamFieldColumn,
      new ColumnInfo( msg( "DuckDBParquetOutputDialog.Fields.Column" ), ColumnInfo.COLUMN_TYPE_TEXT, false ),
      new ColumnInfo( msg( "DuckDBParquetOutputDialog.Fields.Type" ), ColumnInfo.COLUMN_TYPE_CCOMBO, types, true ),
      new ColumnInfo( msg( "DuckDBParquetOutputDialog.Fields.Precision" ), ColumnInfo.COLUMN_TYPE_TEXT, false ),
      new ColumnInfo( msg( "DuckDBParquetOutputDialog.Fields.Scale" ), ColumnInfo.COLUMN_TYPE_TEXT, false ) };
    columns[ 2 ].setToolTip( msg( "DuckDBParquetOutputDialog.Fields.Type.Tooltip" ) );
    wFields = new TableView( transMeta, shell, SWT.BORDER | SWT.FULL_SELECTION | SWT.MULTI, columns,
      output.getFields().length, lsMod, props );
    FormData fdFields = new FormData();
    fdFields.left = new FormAttachment( 0, 0 );
    fdFields.top = new FormAttachment( wlFields, margin );
    fdFields.right = new FormAttachment( 100, 0 );
    fdFields.bottom = new FormAttachment( wLicense, -margin * 2 );
    wFields.setLayoutData( fdFields );

    Label wlHint = new Label( shell, SWT.LEFT | SWT.WRAP );
    wlHint.setText( msg( "DuckDBParquetOutputDialog.Fields.Hint" ) );
    props.setLook( wlHint );
    FormData fdHint = new FormData();
    fdHint.left = new FormAttachment( wlFields, margin * 2 );
    fdHint.top = new FormAttachment( rows.last(), margin * 2 );
    fdHint.right = new FormAttachment( 100, 0 );
    wlHint.setLayoutData( fdHint );

    loadStreamFieldNames();

    wOK.addListener( SWT.Selection, e -> ok() );
    wGet.addListener( SWT.Selection, e -> getFields() );
    wCancel.addListener( SWT.Selection, e -> cancel() );
    shell.addShellListener( new ShellAdapter() {
      @Override
      public void shellClosed( ShellEvent e ) {
        cancel();
      }
    } );

    populate();
    setSize();
    output.setChanged( changed );
    shell.open();
    while ( !shell.isDisposed() ) {
      if ( !display.readAndDispatch() ) {
        display.sleep();
      }
    }
    return stepname;
  }

  private void loadStreamFieldNames() {
    try {
      RowMetaInterface previous = transMeta.getPrevStepFields( stepname );
      String[] names = previous == null ? new String[ 0 ] : previous.getFieldNames();
      Arrays.sort( names, String.CASE_INSENSITIVE_ORDER );
      streamFieldColumn.setComboValues( names );
    } catch ( KettleException e ) {
      logError( "Unable to read the incoming fields", e );
    }
  }

  private void enableDateOptions() {
    boolean specify = wSpecifyDateFormat.getSelection();
    wDateFormat.setEnabled( specify );
    wIncludeDate.setEnabled( !specify );
    wIncludeTime.setEnabled( !specify );
  }

  private void populate() {
    wStepname.selectAll();
    wFilename.setText( Const.NVL( output.getFilename(), "" ) );
    wExtension.setText( Const.NVL( output.getExtension(), "" ) );
    wOverwrite.setSelection( output.isOverwrite() );
    wCreateParentFolder.setSelection( output.isCreateParentFolder() );
    wIncludeDate.setSelection( output.isIncludeDate() );
    wIncludeTime.setSelection( output.isIncludeTime() );
    wSpecifyDateFormat.setSelection( output.isSpecifyDateFormat() );
    wDateFormat.setText( Const.NVL( output.getDateFormat(), "" ) );
    wAddToResult.setSelection( output.isAddToResult() );
    wCompression.setText( Const.NVL( output.getCompression(), "SNAPPY" ).toUpperCase() );
    wRowGroupSize.setText( Const.NVL( output.getRowGroupSize(), "" ) );
    wMemoryLimit.setText( Const.NVL( output.getMemoryLimit(), "" ) );
    enableDateOptions();

    wFields.removeAll();
    for ( DuckDBParquetOutputField field : output.getFields() ) {
      wFields.add( Const.NVL( field.getStreamField(), "" ), Const.NVL( field.getColumn(), "" ),
        Const.NVL( field.getParquetType(), "" ), Const.NVL( field.getPrecision(), "" ),
        Const.NVL( field.getScale(), "" ) );
    }
    wFields.removeEmptyRows();
    wFields.setRowNums();
    wFields.optWidth( true );
  }

  private void getInfo( DuckDBParquetOutputMeta meta ) {
    meta.setFilename( wFilename.getText() );
    meta.setExtension( wExtension.getText() );
    meta.setOverwrite( wOverwrite.getSelection() );
    meta.setCreateParentFolder( wCreateParentFolder.getSelection() );
    meta.setIncludeDate( wIncludeDate.getSelection() );
    meta.setIncludeTime( wIncludeTime.getSelection() );
    meta.setSpecifyDateFormat( wSpecifyDateFormat.getSelection() );
    meta.setDateFormat( wDateFormat.getText() );
    meta.setAddToResult( wAddToResult.getSelection() );
    meta.setCompression( wCompression.getText() );
    meta.setRowGroupSize( wRowGroupSize.getText() );
    meta.setMemoryLimit( wMemoryLimit.getText() );
    List<DuckDBParquetOutputField> fields = new ArrayList<>();
    for ( int i = 0; i < wFields.nrNonEmpty(); i++ ) {
      TableItem item = wFields.getNonEmpty( i );
      DuckDBParquetOutputField field = new DuckDBParquetOutputField();
      field.setStreamField( item.getText( 1 ) );
      field.setColumn( item.getText( 2 ) );
      field.setParquetType( item.getText( 3 ) );
      field.setPrecision( item.getText( 4 ) );
      field.setScale( item.getText( 5 ) );
      fields.add( field );
    }
    meta.setFields( fields.toArray( new DuckDBParquetOutputField[ 0 ] ) );
  }

  private void browse() {
    FileDialog dialog = new FileDialog( shell, SWT.SAVE );
    dialog.setFilterExtensions( new String[] { "*.parquet", "*" } );
    String file = dialog.open();
    if ( file != null ) {
      String ext = "." + Const.NVL( wExtension.getText(), "parquet" );
      wFilename.setText( file.endsWith( ext ) ? file.substring( 0, file.length() - ext.length() ) : file );
    }
  }

  /** Lists every incoming field with the Parquet type it would get by default. */
  private void getFields() {
    try {
      RowMetaInterface previous = transMeta.getPrevStepFields( stepname );
      if ( previous == null || previous.isEmpty() ) {
        return;
      }
      getFieldsFromPrevious( previous, wFields, 1, new int[] { 1, 2 }, new int[] {}, -1, -1,
        ( TableItem item, ValueMetaInterface value ) -> {
          String type = ParquetTypes.defaultOutputType( value.getType() );
          item.setText( 3, type );
          if ( "DECIMAL".equals( type ) ) {
            int precision = value.getLength() > 0 && value.getLength() <= ParquetTypes.MAX_DECIMAL_PRECISION
              ? value.getLength() : ParquetTypes.DEFAULT_DECIMAL_PRECISION;
            int scale = value.getPrecision() >= 0 && value.getPrecision() <= precision
              ? value.getPrecision() : ParquetTypes.DEFAULT_DECIMAL_SCALE;
            item.setText( 4, String.valueOf( precision ) );
            item.setText( 5, String.valueOf( scale ) );
          }
          return true;
        } );
    } catch ( KettleException e ) {
      new ErrorDialog( shell, msg( "DuckDBParquetOutputDialog.GetFields.Error.Title" ),
        msg( "DuckDBParquetOutputDialog.GetFields.Error.Message" ), e );
    }
  }

  private void ok() {
    if ( Const.isEmpty( wStepname.getText() ) ) {
      return;
    }
    stepname = wStepname.getText();
    getInfo( output );
    output.setChanged();
    dispose();
  }

  private void cancel() {
    stepname = null;
    output.setChanged( changed );
    dispose();
  }
}
