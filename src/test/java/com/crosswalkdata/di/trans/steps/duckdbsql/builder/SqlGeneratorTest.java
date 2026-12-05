package com.crosswalkdata.di.trans.steps.duckdbsql.builder;

import com.crosswalkdata.di.trans.steps.parquet.util.DuckDB;
import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;
import org.pentaho.di.core.KettleClientEnvironment;
import org.pentaho.di.core.row.RowMeta;
import org.pentaho.di.core.row.value.ValueMetaBigNumber;
import org.pentaho.di.core.row.value.ValueMetaInteger;
import org.pentaho.di.core.row.value.ValueMetaString;
import org.pentaho.di.core.variables.Variables;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class SqlGeneratorTest {

  private static final Path DATA = Paths.get( "samples/data" ).toAbsolutePath();

  @BeforeClass
  public static void init() throws Exception {
    KettleClientEnvironment.init();
  }

  /** A model over two in-memory sources with known columns (no files needed). */
  private static QueryModel model() {
    QueryModel m = new QueryModel();
    QueryModel.Source o = new QueryModel.Source( "o", QueryModel.SourceType.STREAM, "input" );
    o.columns.add( new QueryModel.Column( "order id", "BIGINT" ) );
    o.columns.add( new QueryModel.Column( "customer_id", "BIGINT" ) );
    o.columns.add( new QueryModel.Column( "amount", "DECIMAL(12,2)" ) );
    o.columns.add( new QueryModel.Column( "status", "VARCHAR" ) );
    o.columns.add( new QueryModel.Column( "ordered", "DATE" ) );
    o.columns.add( new QueryModel.Column( "paid", "BOOLEAN" ) );
    QueryModel.Source c = new QueryModel.Source( "c", QueryModel.SourceType.STREAM, "customers" );
    c.columns.add( new QueryModel.Column( "customer_id", "BIGINT" ) );
    c.columns.add( new QueryModel.Column( "country", "VARCHAR" ) );
    m.sources.add( o );
    m.sources.add( c );
    QueryModel.Join j = new QueryModel.Join( QueryModel.JoinType.LEFT, "c" );
    j.keys.add( new String[] { "o.customer_id", "c.customer_id" } );
    m.joins.add( j );
    return m;
  }

  @Test
  public void aggregationGroupsByTheOtherColumnsAndQuotesIdentifiers() throws Exception {
    QueryModel m = model();
    m.outputs.add( new QueryModel.Output( "c.country", null, null ) );
    m.outputs.add( new QueryModel.Output( "o.amount", QueryModel.Aggregate.SUM, "revenue" ) );
    m.outputs.add( new QueryModel.Output( "o.order id", QueryModel.Aggregate.COUNT_DISTINCT, null ) );
    m.sorts.add( new QueryModel.Sort( "revenue", true ) );
    m.limit = 5;
    assertEquals( "SELECT \"c\".\"country\" AS \"country\",\n"
      + "       sum(\"o\".\"amount\") AS \"revenue\",\n"
      + "       count(DISTINCT \"o\".\"order id\") AS \"count_distinct_order id\"\n"
      + "FROM \"input\" \"o\"\n"
      + "LEFT JOIN \"customers\" \"c\" ON \"o\".\"customer_id\" = \"c\".\"customer_id\"\n"
      + "GROUP BY \"c\".\"country\"\n"
      + "ORDER BY \"revenue\" DESC\n"
      + "LIMIT 5", SqlGenerator.generate( m ) );
  }

  @Test
  public void calculatedAggregatesAreNotGroupedBy() throws Exception {
    QueryModel m = model();
    m.outputs.add( new QueryModel.Output( "c.country", null, null ) );
    m.outputs.add( QueryModel.Output.expression( "upper(c.country)", "country_upper" ) );
    m.outputs.add( QueryModel.Output.expression( "SUM(o.amount) / count(*)", "average" ) );
    String sql = SqlGenerator.generate( m );
    assertTrue( sql, sql.endsWith( "GROUP BY \"c\".\"country\", upper(c.country)" ) );
    m.outputs.remove( 2 );
    assertTrue( "no aggregate, no GROUP BY", !SqlGenerator.generate( m ).contains( "GROUP BY" ) );
  }

  @Test
  public void filterValuesAreTypedFromTheirColumn() throws Exception {
    QueryModel m = model();
    m.filters.add( new QueryModel.Filter( "o.amount", QueryModel.Operator.GE, "100.50" ) );
    m.filters.add( new QueryModel.Filter( "o.status", QueryModel.Operator.IN, "OPEN, O'Brien" ) );
    m.filters.add( new QueryModel.Filter( "o.ordered", QueryModel.Operator.LT, "2026-12-01" ) );
    m.filters.add( new QueryModel.Filter( "o.paid", QueryModel.Operator.EQ, "Y" ) );
    m.filters.add( new QueryModel.Filter( "c.country", QueryModel.Operator.IS_NULL, null ) );
    m.filters.add( new QueryModel.Filter( "o.customer_id", QueryModel.Operator.LIKE, "12%" ) );
    String sql = SqlGenerator.generate( m );
    assertTrue( sql, sql.contains( "WHERE \"o\".\"amount\" >= 100.50\n" ) );
    assertTrue( sql, sql.contains( "\"o\".\"status\" IN ('OPEN', 'O''Brien')" ) );
    assertTrue( sql, sql.contains( "\"o\".\"ordered\" < DATE '2026-12-01'" ) );
    assertTrue( sql, sql.contains( "\"o\".\"paid\" = true" ) );
    assertTrue( sql, sql.contains( "\"c\".\"country\" IS NULL" ) );
    assertTrue( sql, sql.contains( "CAST(\"o\".\"customer_id\" AS VARCHAR) LIKE '12%'" ) );
    assertTrue( "no output columns selects everything", sql.startsWith( "SELECT *\n" ) );
  }

  @Test
  public void mistakesAreExplained() {
    expect( m -> m.filters.add( new QueryModel.Filter( "o.amount", QueryModel.Operator.EQ, "ten" ) ), "not a number" );
    expect( m -> m.filters.add( new QueryModel.Filter( "o.ordered", QueryModel.Operator.EQ, "12/01/2026" ) ), "yyyy-MM-dd" );
    expect( m -> m.outputs.add( new QueryModel.Output( "o.nope", null, null ) ), "has no column 'nope'" );
    expect( m -> m.outputs.add( new QueryModel.Output( "x.amount", null, null ) ), "Unknown source 'x'" );
    expect( m -> m.joins.clear(), "is not joined" );
    expect( m -> m.joins.get( 0 ).keys.clear(), "pick at least one pair" );
    expect( m -> m.outputs.add( new QueryModel.Output( null, QueryModel.Aggregate.SUM, null ) ), "SUM needs a column" );
  }

  private interface Change {
    void apply( QueryModel m );
  }

  private static void expect( Change change, String message ) {
    QueryModel m = model();
    change.apply( m );
    try {
      SqlGenerator.generate( m );
      fail( "expected: " + message );
    } catch ( SqlGenerator.ModelException e ) {
      assertTrue( e.getMessage(), e.getMessage().contains( message ) );
    }
  }

  private static List<String> rows( Connection c, String sql ) throws Exception {
    List<String> out = new ArrayList<>();
    try ( Statement s = c.createStatement(); ResultSet r = s.executeQuery( sql ) ) {
      int n = r.getMetaData().getColumnCount();
      while ( r.next() ) {
        StringBuilder b = new StringBuilder();
        for ( int i = 1; i <= n; i++ ) {
          b.append( i > 1 ? "|" : "" ).append( r.getString( i ) );
        }
        out.add( b.toString() );
      }
    }
    return out;
  }

  /** Orders (Parquet folder) joined to customers (Iceberg) and products (Delta), built through the model. */
  @Test
  public void builtQueryOverLakeFilesMatchesHandWrittenSql() throws Exception {
    Assume.assumeTrue( "needs the bundled DuckDB extensions", DuckDB.bundledExtensions() != null );
    QueryModel m = new QueryModel();
    m.sources.add( new QueryModel.Source( "o", QueryModel.SourceType.PARQUET, DATA.resolve( "orders" ).toString() ) );
    m.sources.add( new QueryModel.Source( "c", SourceDescriber.guessType( DATA.resolve( "lake/iceberg_warehouse/sales/customers" ).toString() ),
      DATA.resolve( "lake/iceberg_warehouse/sales/customers" ).toString() ) );
    m.sources.add( new QueryModel.Source( "p", SourceDescriber.guessType( DATA.resolve( "lake/products_delta" ).toString() ),
      DATA.resolve( "lake/products_delta" ).toString() ) );
    assertEquals( QueryModel.SourceType.ICEBERG, m.sources.get( 1 ).type );
    assertEquals( QueryModel.SourceType.DELTA, m.sources.get( 2 ).type );
    QueryModel.Join jc = new QueryModel.Join( QueryModel.JoinType.INNER, "c" );
    jc.keys.add( new String[] { "o.customer_id", "c.customer_id" } );
    QueryModel.Join jp = new QueryModel.Join( QueryModel.JoinType.INNER, "p" );
    jp.keys.add( new String[] { "o.sku", "p.sku" } );
    m.joins.add( jc );
    m.joins.add( jp );
    m.outputs.add( new QueryModel.Output( "c.country_code", null, "country" ) );
    m.outputs.add( new QueryModel.Output( "p.category", null, null ) );
    m.outputs.add( new QueryModel.Output( "o.quantity", QueryModel.Aggregate.SUM, "units" ) );
    m.outputs.add( new QueryModel.Output( "o.order_id", QueryModel.Aggregate.COUNT, "lines" ) );
    m.filters.add( new QueryModel.Filter( "o.status", QueryModel.Operator.EQ, "COMPLETED" ) );
    m.filters.add( new QueryModel.Filter( "o.quantity", QueryModel.Operator.GT, "0" ) );
    m.sorts.add( new QueryModel.Sort( "country", false ) );
    m.sorts.add( new QueryModel.Sort( "p.category", false ) );
    try ( Connection duckDb = DuckDB.open( null, null ) ) {
      SourceDescriber.describeAll( duckDb, m, null, new Variables() );
      assertTrue( m.qualifiedColumns().contains( "c.country_code" ) );
      String built = SqlGenerator.generate( m );
      String expected = "SELECT c.country_code, p.category, sum(o.quantity), count(o.order_id) "
        + "FROM read_parquet('" + DATA.resolve( "orders" ) + "/**/*.parquet') o "
        + "JOIN read_parquet('" + DATA.resolve( "customers.parquet" ) + "') c USING (customer_id) "
        + "JOIN read_parquet('" + DATA.resolve( "products.parquet" ) + "') p USING (sku) "
        + "WHERE o.status = 'COMPLETED' AND o.quantity > 0 GROUP BY 1, 2 ORDER BY 1, 2";
      List<String> got = rows( duckDb, built );
      assertEquals( 40, got.size() );
      assertEquals( rows( duckDb, expected ), got );
    }
  }

  @Test
  public void variablesStayInTheSqlButColumnsAreReadFromTheResolvedPath() throws Exception {
    QueryModel m = new QueryModel();
    QueryModel.Source o = new QueryModel.Source( "o", QueryModel.SourceType.PARQUET, "${DATA}/orders" );
    o.resolved = DATA.resolve( "orders" ).toString();
    m.sources.add( o );
    m.outputs.add( new QueryModel.Output( "o.order_id", QueryModel.Aggregate.COUNT, "n" ) );
    try ( Connection duckDb = DuckDB.open( null, null ) ) {
      SourceDescriber.describeAll( duckDb, m, null, new Variables() );
      String sql = SqlGenerator.generate( m );
      assertTrue( sql, sql.contains( "read_parquet('${DATA}/orders/**/*.parquet'" ) );
      assertEquals( "[30000]", rows( duckDb, sql.replace( "${DATA}", DATA.toString() ) ).toString() );
    }
  }

  /** The stream source becomes an empty table with the incoming layout, so a built query can be tested. */
  @Test
  public void streamSourceIsDescribedFromTheIncomingFields() throws Exception {
    RowMeta incoming = new RowMeta();
    incoming.addValueMeta( new ValueMetaInteger( "id" ) );
    incoming.addValueMeta( new ValueMetaString( "region" ) );
    incoming.addValueMeta( new ValueMetaBigNumber( "amount" ) );
    QueryModel m = new QueryModel();
    m.sources.add( new QueryModel.Source( "i", QueryModel.SourceType.STREAM, "input" ) );
    m.outputs.add( new QueryModel.Output( "i.region", null, null ) );
    m.outputs.add( new QueryModel.Output( "i.amount", QueryModel.Aggregate.AVG, null ) );
    try ( Connection duckDb = DuckDB.open( null, null ) ) {
      SourceDescriber.describeAll( duckDb, m, incoming, new Variables() );
      assertEquals( "[i.id, i.region, i.amount]", m.qualifiedColumns().toString() );
      assertEquals( "region|avg_amount", String.join( "|", columnsOf( duckDb, SqlGenerator.generate( m ) ) ) );
    }
  }

  @Test
  public void orStartsANewGroupAndAndBindsTighter() throws Exception {
    QueryModel m = model();
    m.filters.add( new QueryModel.Filter( "o.status", QueryModel.Operator.EQ, "OPEN" ) );
    m.filters.add( new QueryModel.Filter( "o.amount", QueryModel.Operator.GT, "100" ) );
    m.filters.add( new QueryModel.Filter( true, "c.country", QueryModel.Operator.EQ, "NL" ) );
    String sql = SqlGenerator.generate( m );
    assertTrue( sql, sql.endsWith( "WHERE (\"o\".\"status\" = 'OPEN' AND \"o\".\"amount\" > 100)\n"
      + "   OR \"c\".\"country\" = 'NL'" ) );

    m.filters.get( 0 ).or = true; // OR on the first filter has nothing to join, so it is plain AND
    m.filters.get( 2 ).or = false;
    assertTrue( SqlGenerator.generate( m ).endsWith( "WHERE \"o\".\"status\" = 'OPEN'\n"
      + "  AND \"o\".\"amount\" > 100\n  AND \"c\".\"country\" = 'NL'" ) );
  }

  /** OR rows give the same rows DuckDB gives for the hand-written condition. */
  @Test
  public void orFiltersRunInDuckDb() throws Exception {
    try ( Connection duckDb = DuckDB.open( null, null ); Statement s = duckDb.createStatement() ) {
      s.execute( "CREATE TABLE input AS SELECT * FROM (VALUES (1, 'OPEN', 50), (2, 'OPEN', 500), (3, 'DONE', 5), "
        + "(4, 'LOST', 900)) t(id, status, amount)" );
      QueryModel m = new QueryModel();
      QueryModel.Source i = new QueryModel.Source( "i", QueryModel.SourceType.STREAM, "input" );
      i.columns.add( new QueryModel.Column( "id", "INTEGER" ) );
      i.columns.add( new QueryModel.Column( "status", "VARCHAR" ) );
      i.columns.add( new QueryModel.Column( "amount", "INTEGER" ) );
      m.sources.add( i );
      m.outputs.add( new QueryModel.Output( "i.id", null, null ) );
      m.filters.add( new QueryModel.Filter( "i.status", QueryModel.Operator.EQ, "OPEN" ) );
      m.filters.add( new QueryModel.Filter( "i.amount", QueryModel.Operator.GT, "100" ) );
      m.filters.add( new QueryModel.Filter( true, "i.status", QueryModel.Operator.EQ, "DONE" ) );
      m.sorts.add( new QueryModel.Sort( "id", false ) );
      List<String> ids = new ArrayList<>();
      try ( ResultSet r = s.executeQuery( SqlGenerator.generate( m ) ) ) {
        while ( r.next() ) {
          ids.add( r.getString( 1 ) );
        }
      }
      assertEquals( "[2, 3]", ids.toString() );
    }
  }

  @Test
  public void savedModelReopensTheSame() throws Exception {
    QueryModel m = model();
    m.sources.get( 1 ).type = QueryModel.SourceType.PARQUET;
    m.sources.get( 1 ).location = "${DATA}/customers <&> 'x'.parquet";
    m.outputs.add( new QueryModel.Output( "c.country", null, null ) );
    m.outputs.add( new QueryModel.Output( "o.amount", QueryModel.Aggregate.SUM, "revenue" ) );
    m.outputs.add( QueryModel.Output.expression( "count(*) FILTER (WHERE o.paid)", "paid <orders>" ) );
    m.filters.add( new QueryModel.Filter( "o.status", QueryModel.Operator.NOT_IN, "A, B" ) );
    m.filters.add( new QueryModel.Filter( true, "c.country", QueryModel.Operator.IS_NULL, null ) );
    m.sorts.add( new QueryModel.Sort( "revenue", true ) );
    m.distinct = true;
    m.limit = 25;

    QueryModel back = QueryModelXml.parse( QueryModelXml.toXml( m ) );
    for ( QueryModel.Source s : m.sources ) {
      back.source( s.alias ).columns.addAll( s.columns ); // columns are read again when the builder opens
    }
    assertEquals( SqlGenerator.generate( m ), SqlGenerator.generate( back ) );
    assertEquals( "${DATA}/customers <&> 'x'.parquet", back.sources.get( 1 ).location );
    assertEquals( QueryModel.JoinType.LEFT, back.joins.get( 0 ).type );
    assertTrue( back.filters.get( 1 ).or );
  }

  @Test
  public void unreadableSavedModelStartsNew() {
    assertEquals( null, QueryModelXml.parse( null ) );
    assertEquals( null, QueryModelXml.parse( "<not xml" ) );
    assertEquals( null, QueryModelXml.parse( "<other/>" ) );
  }

  /** Sample rows from the previous steps are matched to the incoming layout by name and fill the stream table. */
  @Test
  public void streamSampleRowsAreTestedAgainst() throws Exception {
    RowMeta incoming = new RowMeta();
    incoming.addValueMeta( new ValueMetaInteger( "id" ) );
    incoming.addValueMeta( new ValueMetaString( "region" ) );
    RowMeta sample = new RowMeta(); // a different order, an extra field, and a binary-stored string
    sample.addValueMeta( new ValueMetaString( "extra" ) );
    ValueMetaString region = new ValueMetaString( "region" );
    region.setStorageType( org.pentaho.di.core.row.ValueMetaInterface.STORAGE_TYPE_BINARY_STRING );
    region.setStorageMetadata( new ValueMetaString( "region" ) );
    sample.addValueMeta( region );
    sample.addValueMeta( new ValueMetaInteger( "id" ) );
    List<Object[]> rows = new ArrayList<>();
    rows.add( new Object[] { "x", "EU".getBytes( "UTF-8" ), 1L } );
    rows.add( new Object[] { "y", "US".getBytes( "UTF-8" ), 2L } );
    rows.add( new Object[] { "z", "EU".getBytes( "UTF-8" ), 3L } );
    List<Object[]> aligned = SourceDescriber.alignRows( incoming, sample, rows );
    assertEquals( 1L, aligned.get( 0 )[ 0 ] );
    assertEquals( "EU", aligned.get( 0 )[ 1 ] );

    QueryModel m = new QueryModel();
    m.sources.add( new QueryModel.Source( "i", QueryModel.SourceType.STREAM, "input" ) );
    m.outputs.add( new QueryModel.Output( "i.region", null, null ) );
    m.outputs.add( new QueryModel.Output( "i.id", QueryModel.Aggregate.COUNT, "n" ) );
    m.sorts.add( new QueryModel.Sort( "region", false ) );
    try ( Connection duckDb = DuckDB.open( null, null ) ) {
      SourceDescriber.describeAll( duckDb, m, incoming, new Variables(), aligned );
      List<String> out = new ArrayList<>();
      try ( Statement s = duckDb.createStatement(); ResultSet r = s.executeQuery( SqlGenerator.generate( m ) ) ) {
        while ( r.next() ) {
          out.add( r.getString( 1 ) + "=" + r.getLong( 2 ) );
        }
      }
      assertEquals( "[EU=2, US=1]", out.toString() );
    }
  }

  private static List<String> columnsOf( Connection c, String sql ) throws Exception {
    List<String> out = new ArrayList<>();
    try ( Statement s = c.createStatement(); ResultSet r = s.executeQuery( "DESCRIBE " + sql ) ) {
      while ( r.next() ) {
        out.add( r.getString( "column_name" ) );
      }
    }
    return out;
  }
}
