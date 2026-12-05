package com.crosswalkdata.di.ui.trans.steps.duckdbsql;

import com.crosswalkdata.di.trans.steps.duckdbsql.DuckDBSqlMeta;
import com.crosswalkdata.di.trans.steps.duckdbsql.builder.QueryModel;
import com.crosswalkdata.di.trans.steps.duckdbsql.builder.SourceDescriber;
import com.crosswalkdata.di.trans.steps.duckdbsql.builder.SqlGenerator;
import com.crosswalkdata.di.trans.steps.parquet.util.DuckDB;
import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.CTabFolder;
import org.eclipse.swt.custom.CTabItem;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.events.ModifyListener;
import org.eclipse.swt.layout.FormAttachment;
import org.eclipse.swt.layout.FormData;
import org.eclipse.swt.layout.FormLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.DirectoryDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.List;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;
import org.pentaho.di.core.Const;
import org.pentaho.di.core.row.RowMeta;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaString;
import org.pentaho.di.i18n.BaseMessages;
import org.pentaho.di.trans.TransMeta;
import org.pentaho.di.ui.core.PropsUI;
import org.pentaho.di.ui.core.dialog.ErrorDialog;
import org.pentaho.di.ui.core.dialog.PreviewRowsDialog;
import org.pentaho.di.ui.core.widget.ColumnInfo;
import org.pentaho.di.ui.core.widget.TableView;
import org.pentaho.di.ui.trans.step.BaseStepDialog;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Visual query builder for the DuckDB SQL step: sources, joins, columns (with aggregates), filters, sort and limit,
 * with a live SQL preview and a test run. Opens with a saved model when given one. Returns the generated SQL, or null
 * when cancelled; {@link #model()} is then the model that produced it.
 */
public class QueryBuilderDialog {

  private static final Class<?> PKG = DuckDBSqlMeta.class;
  private static final int TEST_ROWS = 20;
  private static final int DEFAULT_SAMPLE_ROWS = 1000;

  private final Shell parent;
  private final TransMeta transMeta;
  private final String stepname;
  private final RowMetaInterface incoming;
  private final String inputTable;
  private final QueryModel initial;
  private final PropsUI props = PropsUI.getInstance();

  private Shell shell;
  private TableView wSources;
  private TableView wJoins;
  private TableView wColumns;
  private TableView wFilters;
  private TableView wSorts;
  private Button wDistinct;
  private Text wLimit;
  private Text wSql;
  private List wAvailable;
  private ColumnInfo[] columnPickers;
  private ColumnInfo joinSourcePicker;
  /** Columns read per source alias, kept when the Sources table is re-read. */
  private final Map<String, java.util.List<QueryModel.Column>> described = new LinkedHashMap<>();
  private String result;
  private QueryModel used;
  /** Sample rows for the stream source, fetched once per builder session; null until asked. */
  private java.util.List<Object[]> sampleRows;
  private String sampleNote;

  public QueryBuilderDialog( Shell parent, TransMeta transMeta, String stepname, RowMetaInterface incoming,
                             String inputTable ) {
    this( parent, transMeta, stepname, incoming, inputTable, null );
  }

  /** @param initial the model to start from (the step's saved builder model), or null to start new */
  public QueryBuilderDialog( Shell parent, TransMeta transMeta, String stepname, RowMetaInterface incoming,
                             String inputTable, QueryModel initial ) {
    this.initial = initial;
    this.parent = parent;
    this.transMeta = transMeta;
    this.stepname = stepname;
    this.incoming = incoming;
    this.inputTable = Const.isEmpty( inputTable ) ? "input" : inputTable;
  }

  private static String msg( String key ) {
    return BaseMessages.getString( PKG, key );
  }

  public String open() {
    Display display = parent.getDisplay();
    shell = new Shell( parent, SWT.DIALOG_TRIM | SWT.RESIZE | SWT.MAX | SWT.APPLICATION_MODAL );
    props.setLook( shell );
    shell.setText( msg( "QueryBuilder.Title" ) );
    FormLayout layout = new FormLayout();
    layout.marginWidth = Const.FORM_MARGIN;
    layout.marginHeight = Const.FORM_MARGIN;
    shell.setLayout( layout );
    int margin = Const.MARGIN;
    ModifyListener regenerate = e -> refreshSql();

    Button wUse = button( "QueryBuilder.Use" );
    Button wTest = button( "QueryBuilder.Test" );
    Button wCancel = button( "System.Button.Cancel" );
    BaseStepDialog.positionBottomButtons( shell, new Button[] { wUse, wTest, wCancel }, margin, null );

    SashForm sash = new SashForm( shell, SWT.VERTICAL );
    props.setLook( sash );
    FormData fdSash = new FormData();
    fdSash.left = new FormAttachment( 0, 0 );
    fdSash.right = new FormAttachment( 100, 0 );
    fdSash.top = new FormAttachment( 0, 0 );
    fdSash.bottom = new FormAttachment( wUse, -margin * 2 );
    sash.setLayoutData( fdSash );

    CTabFolder tabs = new CTabFolder( sash, SWT.BORDER );
    props.setLook( tabs, PropsUI.WIDGET_STYLE_TAB );

    // 1. Sources
    Composite sources = tab( tabs, "QueryBuilder.Tab.Sources" );
    Label hint = label( sources, "QueryBuilder.Sources.Help", null );
    Button wAddFile = new Button( sources, SWT.PUSH );
    wAddFile.setText( msg( "QueryBuilder.AddFile" ) );
    Button wAddFolder = new Button( sources, SWT.PUSH );
    wAddFolder.setText( msg( "QueryBuilder.AddFolder" ) );
    Button wRead = new Button( sources, SWT.PUSH );
    wRead.setText( msg( "QueryBuilder.ReadColumns" ) );
    place( wAddFile, hint, null );
    place( wAddFolder, hint, wAddFile );
    place( wRead, hint, wAddFolder );
    String[] types = Arrays.stream( QueryModel.SourceType.values() ).map( Enum::name ).toArray( String[]::new );
    wSources = new TableView( transMeta, sources, SWT.BORDER | SWT.FULL_SELECTION | SWT.MULTI, new ColumnInfo[] {
      text( "QueryBuilder.Sources.Alias" ),
      new ColumnInfo( msg( "QueryBuilder.Sources.Type" ), ColumnInfo.COLUMN_TYPE_CCOMBO, types, true ),
      text( "QueryBuilder.Sources.Location" ) }, 1, regenerate, props );
    wAvailable = new List( sources, SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL );
    props.setLook( wAvailable );
    FormData fdAvail = new FormData();
    fdAvail.right = new FormAttachment( 100, 0 );
    fdAvail.top = new FormAttachment( wAddFile, margin );
    fdAvail.bottom = new FormAttachment( 100, 0 );
    fdAvail.left = new FormAttachment( 70, 0 );
    wAvailable.setLayoutData( fdAvail );
    FormData fdSources = new FormData();
    fdSources.left = new FormAttachment( 0, 0 );
    fdSources.right = new FormAttachment( wAvailable, -margin );
    fdSources.top = new FormAttachment( wAddFile, margin );
    fdSources.bottom = new FormAttachment( 100, 0 );
    wSources.setLayoutData( fdSources );
    wAddFile.addListener( SWT.Selection, e -> addFile( false ) );
    wAddFolder.addListener( SWT.Selection, e -> addFile( true ) );
    wRead.addListener( SWT.Selection, e -> readColumns( true ) );

    // 2. Joins
    Composite joins = tab( tabs, "QueryBuilder.Tab.Joins" );
    Label jHint = label( joins, "QueryBuilder.Joins.Help", null );
    String[] joinTypes = Arrays.stream( QueryModel.JoinType.values() ).map( Enum::name ).toArray( String[]::new );
    joinSourcePicker = new ColumnInfo( msg( "QueryBuilder.Joins.Source" ), ColumnInfo.COLUMN_TYPE_CCOMBO, new String[] { "" }, true );
    ColumnInfo leftKey = picker( "QueryBuilder.Joins.Left" );
    ColumnInfo rightKey = picker( "QueryBuilder.Joins.Right" );
    wJoins = table( joins, jHint, new ColumnInfo[] {
      new ColumnInfo( msg( "QueryBuilder.Joins.Type" ), ColumnInfo.COLUMN_TYPE_CCOMBO, joinTypes, true ),
      joinSourcePicker, leftKey, rightKey }, regenerate );

    // 3. Columns
    Composite columns = tab( tabs, "QueryBuilder.Tab.Columns" );
    wDistinct = new Button( columns, SWT.CHECK );
    wDistinct.setText( msg( "QueryBuilder.Distinct" ) );
    props.setLook( wDistinct );
    wDistinct.addListener( SWT.Selection, e -> refreshSql() );
    Label cHint = label( columns, "QueryBuilder.Columns.Help", wDistinct );
    String[] aggregates = Arrays.stream( QueryModel.Aggregate.values() ).map( Enum::name ).toArray( String[]::new );
    ColumnInfo column = picker( "QueryBuilder.Columns.Column" );
    wColumns = table( columns, cHint, new ColumnInfo[] { column,
      new ColumnInfo( msg( "QueryBuilder.Columns.Aggregate" ), ColumnInfo.COLUMN_TYPE_CCOMBO, aggregates, true ),
      text( "QueryBuilder.Columns.Expression" ), text( "QueryBuilder.Columns.Name" ) }, regenerate );

    // 4. Filters
    Composite filters = tab( tabs, "QueryBuilder.Tab.Filters" );
    Label fHint = label( filters, "QueryBuilder.Filters.Help", null );
    String[] ops = Arrays.stream( QueryModel.Operator.values() ).map( QueryModel.Operator::label ).toArray( String[]::new );
    ColumnInfo filterColumn = picker( "QueryBuilder.Filters.Column" );
    wFilters = table( filters, fHint, new ColumnInfo[] {
      new ColumnInfo( msg( "QueryBuilder.Filters.AndOr" ), ColumnInfo.COLUMN_TYPE_CCOMBO, new String[] { "AND", "OR" }, true ),
      filterColumn,
      new ColumnInfo( msg( "QueryBuilder.Filters.Operator" ), ColumnInfo.COLUMN_TYPE_CCOMBO, ops, true ),
      text( "QueryBuilder.Filters.Value" ) }, regenerate );

    // 5. Sort & limit
    Composite sort = tab( tabs, "QueryBuilder.Tab.Sort" );
    Label lLimit = new Label( sort, SWT.LEFT );
    lLimit.setText( msg( "QueryBuilder.Limit" ) );
    props.setLook( lLimit );
    wLimit = new Text( sort, SWT.SINGLE | SWT.BORDER );
    props.setLook( wLimit );
    FormData fdl = new FormData();
    fdl.left = new FormAttachment( 0, 0 );
    fdl.top = new FormAttachment( 0, margin + 3 );
    lLimit.setLayoutData( fdl );
    FormData fdLimit = new FormData();
    fdLimit.left = new FormAttachment( lLimit, margin );
    fdLimit.top = new FormAttachment( 0, margin );
    fdLimit.width = 100;
    wLimit.setLayoutData( fdLimit );
    wLimit.addModifyListener( regenerate );
    ColumnInfo sortColumn = picker( "QueryBuilder.Sort.Column" );
    wSorts = table( sort, wLimit, new ColumnInfo[] { sortColumn,
      new ColumnInfo( msg( "QueryBuilder.Sort.Direction" ), ColumnInfo.COLUMN_TYPE_CCOMBO, new String[] { "ASC", "DESC" }, true ) },
      regenerate );
    columnPickers = new ColumnInfo[] { leftKey, rightKey, column, filterColumn, sortColumn };

    // SQL preview
    Composite preview = new Composite( sash, SWT.NONE );
    props.setLook( preview );
    preview.setLayout( new FormLayout() );
    Label lSql = new Label( preview, SWT.LEFT );
    lSql.setText( msg( "QueryBuilder.Preview" ) );
    props.setLook( lSql );
    FormData fdLSql = new FormData();
    fdLSql.left = new FormAttachment( 0, 0 );
    fdLSql.top = new FormAttachment( 0, margin );
    lSql.setLayoutData( fdLSql );
    wSql = new Text( preview, SWT.MULTI | SWT.BORDER | SWT.V_SCROLL | SWT.H_SCROLL | SWT.READ_ONLY );
    props.setLook( wSql, PropsUI.WIDGET_STYLE_FIXED );
    FormData fdSql = new FormData();
    fdSql.left = new FormAttachment( 0, 0 );
    fdSql.right = new FormAttachment( 100, 0 );
    fdSql.top = new FormAttachment( lSql, margin );
    fdSql.bottom = new FormAttachment( 100, 0 );
    wSql.setLayoutData( fdSql );
    sash.setWeights( new int[] { 62, 38 } );
    tabs.setSelection( 0 );
    tabs.addListener( SWT.Selection, e -> {
      fitColumns();
      refreshSql();
    } );

    wUse.addListener( SWT.Selection, e -> use() );
    wTest.addListener( SWT.Selection, e -> test() );
    wCancel.addListener( SWT.Selection, e -> shell.dispose() );

    if ( initial != null && !initial.sources.isEmpty() ) {
      load( initial );
    } else {
      // Start from the incoming stream when there is one.
      wSources.removeAll();
      if ( incoming != null && !incoming.isEmpty() ) {
        wSources.add( "i", QueryModel.SourceType.STREAM.name(), inputTable );
      }
      finish( wSources );
    }
    readColumns( false );

    BaseStepDialog.setSize( shell, 900, 640, true );
    shell.open();
    while ( !shell.isDisposed() ) {
      if ( !display.readAndDispatch() ) {
        display.sleep();
      }
    }
    return result;
  }

  /** The model behind the SQL returned by {@link #open()}, or null when cancelled. */
  public QueryModel model() {
    return used;
  }

  /** Fills every tab from a saved model; the columns are read afterwards. */
  private void load( QueryModel m ) {
    wSources.removeAll();
    for ( QueryModel.Source s : m.sources ) {
      wSources.add( nvl( s.alias ), s.type.name(), nvl( s.location ) );
    }
    wJoins.removeAll();
    for ( QueryModel.Join j : m.joins ) {
      if ( j.keys.isEmpty() ) {
        wJoins.add( j.type.name(), nvl( j.right ), "", "" );
      }
      for ( String[] k : j.keys ) {
        wJoins.add( j.type.name(), nvl( j.right ), nvl( k[ 0 ] ), nvl( k[ 1 ] ) );
      }
    }
    wColumns.removeAll();
    for ( QueryModel.Output o : m.outputs ) {
      wColumns.add( nvl( o.column ), o.aggregate == QueryModel.Aggregate.NONE ? "" : o.aggregate.name(),
        nvl( o.expression ), nvl( o.name ) );
    }
    wFilters.removeAll();
    for ( int i = 0; i < m.filters.size(); i++ ) {
      QueryModel.Filter f = m.filters.get( i );
      wFilters.add( i == 0 ? "" : f.or ? "OR" : "AND", nvl( f.column ), f.operator == null ? "" : f.operator.label(),
        nvl( f.value ) );
    }
    wSorts.removeAll();
    for ( QueryModel.Sort s : m.sorts ) {
      wSorts.add( nvl( s.column ), s.descending ? "DESC" : "ASC" );
    }
    for ( TableView t : new TableView[] { wSources, wJoins, wColumns, wFilters, wSorts } ) {
      finish( t );
    }
    wDistinct.setSelection( m.distinct );
    wLimit.setText( m.limit > 0 ? String.valueOf( m.limit ) : "" );
  }

  private static void finish( TableView t ) {
    t.removeEmptyRows();
    t.setRowNums();
    t.optWidth( true );
  }

  private static String nvl( String s ) {
    return s == null ? "" : s;
  }

  // ---------------------------------------------------------------- building blocks

  private Button button( String key ) {
    Button b = new Button( shell, SWT.PUSH );
    b.setText( msg( key ) );
    return b;
  }

  private Composite tab( CTabFolder folder, String key ) {
    CTabItem item = new CTabItem( folder, SWT.NONE );
    item.setText( msg( key ) );
    Composite c = new Composite( folder, SWT.NONE );
    props.setLook( c );
    FormLayout fl = new FormLayout();
    fl.marginWidth = Const.FORM_MARGIN;
    fl.marginHeight = Const.FORM_MARGIN;
    c.setLayout( fl );
    item.setControl( c );
    return c;
  }

  private Label label( Composite parent, String key, Control above ) {
    Label l = new Label( parent, SWT.LEFT | SWT.WRAP );
    l.setText( msg( key ) );
    props.setLook( l );
    FormData fd = new FormData();
    fd.left = new FormAttachment( 0, 0 );
    fd.right = new FormAttachment( 100, 0 );
    fd.top = above == null ? new FormAttachment( 0, 0 ) : new FormAttachment( above, Const.MARGIN );
    l.setLayoutData( fd );
    return l;
  }

  private void place( Button b, Control above, Control leftOf ) {
    props.setLook( b );
    FormData fd = new FormData();
    fd.top = new FormAttachment( above, Const.MARGIN );
    fd.left = leftOf == null ? new FormAttachment( 0, 0 ) : new FormAttachment( leftOf, Const.MARGIN );
    b.setLayoutData( fd );
  }

  private ColumnInfo text( String key ) {
    return new ColumnInfo( msg( key ), ColumnInfo.COLUMN_TYPE_TEXT, false );
  }

  private ColumnInfo picker( String key ) {
    return new ColumnInfo( msg( key ), ColumnInfo.COLUMN_TYPE_CCOMBO, new String[] { "" }, false );
  }

  private TableView table( Composite parent, Control above, ColumnInfo[] columns, ModifyListener listener ) {
    TableView t = new TableView( transMeta, parent, SWT.BORDER | SWT.FULL_SELECTION | SWT.MULTI, columns, 1,
      listener, props );
    FormData fd = new FormData();
    fd.left = new FormAttachment( 0, 0 );
    fd.right = new FormAttachment( 100, 0 );
    fd.top = new FormAttachment( above, Const.MARGIN );
    fd.bottom = new FormAttachment( 100, 0 );
    t.setLayoutData( fd );
    return t;
  }

  // ---------------------------------------------------------------- actions

  private void addFile( boolean folder ) {
    String location;
    if ( folder ) {
      location = new DirectoryDialog( shell, SWT.OPEN ).open();
    } else {
      FileDialog d = new FileDialog( shell, SWT.OPEN );
      d.setFilterExtensions( new String[] { "*.parquet;*.csv;*.tsv;*.txt;*.json;*.jsonl;*.ndjson;*.metadata.json", "*" } );
      location = d.open();
    }
    if ( location == null ) {
      return;
    }
    QueryModel current = sourcesOnly();
    wSources.add( SourceDescriber.suggestAlias( location, current ), SourceDescriber.guessType( location ).name(), location );
    wSources.removeEmptyRows();
    wSources.setRowNums();
    wSources.optWidth( true );
    readColumns( true );
  }

  /** Reads every source's columns and refreshes the column pick lists. */
  private void readColumns( boolean showErrors ) {
    QueryModel m = sourcesOnly();
    described.clear();
    try ( Connection duckDb = DuckDB.open( null, null ) ) {
      SourceDescriber.describeAll( duckDb, m, incoming, transMeta );
      for ( QueryModel.Source s : m.sources ) {
        described.put( s.alias.toLowerCase( Locale.ROOT ), new ArrayList<>( s.columns ) );
      }
    } catch ( Exception e ) {
      if ( showErrors ) {
        new ErrorDialog( shell, msg( "QueryBuilder.Title" ), msg( "QueryBuilder.ReadColumns.Error" ), e );
      }
    }
    java.util.List<String> qualified = new ArrayList<>();
    wAvailable.removeAll();
    for ( QueryModel.Source s : m.sources ) {
      for ( QueryModel.Column c : described.getOrDefault( s.alias.toLowerCase( Locale.ROOT ), new ArrayList<>() ) ) {
        qualified.add( s.alias + "." + c.name );
        wAvailable.add( s.alias + "." + c.name + "   " + c.type );
      }
    }
    String[] names = qualified.toArray( new String[ 0 ] );
    for ( ColumnInfo p : columnPickers ) {
      p.setComboValues( names );
    }
    joinSourcePicker.setComboValues( m.sources.stream().skip( 1 ).map( s -> s.alias ).toArray( String[]::new ) );
    fitColumns();
    refreshSql();
  }

  /** PDI's ${Internal.Entry.Current.Directory} is a file: URL; DuckDB and the file checks need a path. */
  private static String localPath( String value ) {
    if ( value != null && value.startsWith( "file:" ) ) {
      try {
        return java.nio.file.Paths.get( java.net.URI.create( value.replace( " ", "%20" ) ) ).toString();
      } catch ( IllegalArgumentException e ) {
        return value;
      }
    }
    return value;
  }

  /** Widens every table's columns to fit their content. */
  private void fitColumns() {
    for ( TableView t : new TableView[] { wSources, wJoins, wColumns, wFilters, wSorts } ) {
      if ( t != null && !t.isDisposed() ) {
        t.optWidth( true );
      }
    }
  }

  /** The sources as entered (without columns). */
  private QueryModel sourcesOnly() {
    QueryModel m = new QueryModel();
    for ( int i = 0; i < wSources.nrNonEmpty(); i++ ) {
      TableItem t = wSources.getNonEmpty( i );
      QueryModel.SourceType type;
      try {
        type = QueryModel.SourceType.valueOf( t.getText( 2 ).trim().toUpperCase( Locale.ROOT ) );
      } catch ( IllegalArgumentException e ) {
        type = SourceDescriber.guessType( t.getText( 3 ) );
      }
      String alias = Const.isEmpty( t.getText( 1 ) ) ? SourceDescriber.suggestAlias( t.getText( 3 ), m ) : t.getText( 1 ).trim();
      QueryModel.Source source = new QueryModel.Source( alias, type, t.getText( 3 ).trim() );
      String resolved = transMeta.environmentSubstitute( source.location );
      source.resolved = resolved.equals( source.location ) ? null : localPath( resolved );
      m.sources.add( source );
    }
    return m;
  }

  /** The full model from every tab, using the columns read last. */
  private QueryModel collect() {
    QueryModel m = sourcesOnly();
    for ( QueryModel.Source s : m.sources ) {
      java.util.List<QueryModel.Column> cols = described.get( s.alias.toLowerCase( Locale.ROOT ) );
      if ( cols != null ) {
        s.columns.addAll( cols );
      }
    }
    Map<String, QueryModel.Join> byRight = new LinkedHashMap<>();
    for ( int i = 0; i < wJoins.nrNonEmpty(); i++ ) {
      TableItem t = wJoins.getNonEmpty( i );
      String right = t.getText( 2 ).trim();
      QueryModel.Join j = byRight.computeIfAbsent( right.toLowerCase( Locale.ROOT ), k -> {
        QueryModel.JoinType type;
        try {
          type = QueryModel.JoinType.valueOf( t.getText( 1 ).trim().toUpperCase( Locale.ROOT ) );
        } catch ( IllegalArgumentException e ) {
          type = QueryModel.JoinType.INNER;
        }
        return new QueryModel.Join( type, right );
      } );
      if ( !Const.isEmpty( t.getText( 3 ) ) || !Const.isEmpty( t.getText( 4 ) ) ) {
        j.keys.add( new String[] { t.getText( 3 ).trim(), t.getText( 4 ).trim() } );
      }
    }
    m.joins.addAll( byRight.values() );
    for ( int i = 0; i < wColumns.nrNonEmpty(); i++ ) {
      TableItem t = wColumns.getNonEmpty( i );
      QueryModel.Aggregate agg;
      try {
        agg = Const.isEmpty( t.getText( 2 ) ) ? QueryModel.Aggregate.NONE
          : QueryModel.Aggregate.valueOf( t.getText( 2 ).trim().toUpperCase( Locale.ROOT ) );
      } catch ( IllegalArgumentException e ) {
        agg = QueryModel.Aggregate.NONE;
      }
      QueryModel.Output o = new QueryModel.Output( t.getText( 1 ), agg, t.getText( 4 ) );
      o.expression = t.getText( 3 );
      m.outputs.add( o );
    }
    for ( int i = 0; i < wFilters.nrNonEmpty(); i++ ) {
      TableItem t = wFilters.getNonEmpty( i );
      m.filters.add( new QueryModel.Filter( "OR".equalsIgnoreCase( t.getText( 1 ).trim() ), t.getText( 2 ),
        QueryModel.Operator.of( t.getText( 3 ) ), t.getText( 4 ) ) );
    }
    for ( int i = 0; i < wSorts.nrNonEmpty(); i++ ) {
      TableItem t = wSorts.getNonEmpty( i );
      m.sorts.add( new QueryModel.Sort( t.getText( 1 ), "DESC".equalsIgnoreCase( t.getText( 2 ).trim() ) ) );
    }
    m.distinct = wDistinct.getSelection();
    m.limit = Const.toLong( wLimit.getText(), 0 );
    return m;
  }

  private String refreshSql() {
    if ( wSql == null || wSql.isDisposed() ) {
      return null;
    }
    try {
      String sql = SqlGenerator.generate( collect() );
      wSql.setText( sql );
      return sql;
    } catch ( SqlGenerator.ModelException e ) {
      wSql.setText( "-- " + e.getMessage() );
      return null;
    }
  }

  /** Runs the query (first rows only) and shows the result or the error. */
  private void test() {
    String sql = refreshSql();
    if ( sql == null ) {
      return;
    }
    try ( Connection duckDb = DuckDB.open( null, null ) ) {
      QueryModel m = sourcesOnly();
      boolean usesStream = m.sources.stream().anyMatch( x -> x.type == QueryModel.SourceType.STREAM );
      if ( usesStream && sampleRows == null ) {
        fetchSample();
      }
      // creates the stream table, holding the sample rows when there are any
      SourceDescriber.describeAll( duckDb, m, incoming, transMeta, usesStream ? sampleRows : null );
      RowMeta rowMeta = new RowMeta();
      java.util.List<Object[]> rows = new ArrayList<>();
      try ( Statement s = duckDb.createStatement();
            ResultSet r = s.executeQuery( "SELECT * FROM (" + transMeta.environmentSubstitute( sql ) + ") AS q LIMIT "
              + TEST_ROWS ) ) {
        int n = r.getMetaData().getColumnCount();
        for ( int i = 1; i <= n; i++ ) {
          rowMeta.addValueMeta( new ValueMetaString( r.getMetaData().getColumnLabel( i ) ) );
        }
        while ( r.next() ) {
          Object[] row = new Object[ n ];
          for ( int i = 1; i <= n; i++ ) {
            row[ i - 1 ] = r.getString( i );
          }
          rows.add( row );
        }
      }
      String note = usesStream ? sampleNote : null;
      new PreviewRowsDialog( shell, transMeta, SWT.NONE, stepname, rowMeta, rows, note ).open();
    } catch ( Exception e ) {
      new ErrorDialog( shell, msg( "QueryBuilder.Title" ), msg( "QueryBuilder.Test.Error" ), e );
    }
  }

  /**
   * Asks how many rows to take from the steps before this one and runs them in preview mode, like Spoon's Preview.
   * Cancel or 0 tests with an empty stream. The answer is kept until the builder closes.
   */
  private void fetchSample() {
    sampleRows = new ArrayList<>();
    sampleNote = msg( "QueryBuilder.Test.StreamNote" );
    org.pentaho.di.trans.step.StepMeta self = transMeta.findStep( stepname );
    java.util.List<org.pentaho.di.trans.step.StepMeta> previous =
      self == null ? new ArrayList<>() : transMeta.findPreviousSteps( self, false );
    if ( previous.isEmpty() || incoming == null || incoming.isEmpty() ) {
      return;
    }
    String names = previous.stream().map( org.pentaho.di.trans.step.StepMeta::getName )
      .collect( java.util.stream.Collectors.joining( ", " ) );
    int size = new org.pentaho.di.ui.core.dialog.EnterNumberDialog( shell, DEFAULT_SAMPLE_ROWS,
      msg( "QueryBuilder.Sample.Title" ), BaseMessages.getString( PKG, "QueryBuilder.Sample.Message", names ) ).open();
    if ( size <= 0 ) {
      return;
    }
    String[] stepNames = previous.stream().map( org.pentaho.di.trans.step.StepMeta::getName ).toArray( String[]::new );
    int[] sizes = new int[ stepNames.length ];
    Arrays.fill( sizes, size );
    org.pentaho.di.ui.trans.dialog.TransPreviewProgressDialog progress =
      new org.pentaho.di.ui.trans.dialog.TransPreviewProgressDialog( shell, transMeta, stepNames, sizes );
    progress.open();
    if ( progress.isCancelled() ) {
      return;
    }
    try {
      for ( String name : stepNames ) {
        sampleRows.addAll( SourceDescriber.alignRows( incoming, progress.getPreviewRowsMeta( name ),
          progress.getPreviewRows( name ) ) );
      }
    } catch ( Exception e ) {
      sampleRows.clear();
      new ErrorDialog( shell, msg( "QueryBuilder.Title" ), msg( "QueryBuilder.Sample.Error" ), e );
      return;
    }
    sampleNote = BaseMessages.getString( PKG, "QueryBuilder.Test.SampleNote", String.valueOf( sampleRows.size() ), names );
  }

  private void use() {
    String sql = refreshSql();
    if ( sql != null ) {
      result = sql;
      used = collect();
      shell.dispose();
    }
  }
}
