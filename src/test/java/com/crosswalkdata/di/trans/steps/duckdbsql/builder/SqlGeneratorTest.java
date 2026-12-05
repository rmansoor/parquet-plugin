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
