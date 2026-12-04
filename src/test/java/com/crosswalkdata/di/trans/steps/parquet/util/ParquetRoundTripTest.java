package com.crosswalkdata.di.trans.steps.parquet.util;

import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.pentaho.di.core.KettleClientEnvironment;
import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.core.logging.LogChannel;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaBigNumber;
import org.pentaho.di.core.row.value.ValueMetaBinary;
import org.pentaho.di.core.row.value.ValueMetaBoolean;
import org.pentaho.di.core.row.value.ValueMetaDate;
import org.pentaho.di.core.row.value.ValueMetaInteger;
import org.pentaho.di.core.row.value.ValueMetaNumber;
import org.pentaho.di.core.row.value.ValueMetaString;
import org.pentaho.di.core.row.value.ValueMetaTimestamp;
import org.pentaho.di.core.variables.Variables;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class ParquetRoundTripTest {

  @Rule
  public TemporaryFolder folder = new TemporaryFolder();

  @BeforeClass
  public static void initKettle() throws Exception {
    KettleClientEnvironment.init();
  }

  private static final ValueMetaInterface[] STREAM = {
    new ValueMetaString( "name" ), new ValueMetaInteger( "id" ), new ValueMetaNumber( "ratio" ),
    new ValueMetaBigNumber( "amount" ), new ValueMetaBoolean( "active" ), new ValueMetaDate( "created" ),
    new ValueMetaTimestamp( "precise" ), new ValueMetaBinary( "payload" ) };

  private static final Timestamp PRECISE = timestamp( 1_700_000_000_123L, 123_456_000 );

  private static Timestamp timestamp( long millis, int nanos ) {
    Timestamp t = new Timestamp( millis );
    t.setNanos( nanos );
    return t;
  }

  private static List<ParquetRowWriter.Column> defaultColumns() {
    List<ParquetRowWriter.Column> columns = new ArrayList<>();
    for ( int i = 0; i < STREAM.length; i++ ) {
      String type = ParquetTypes.defaultOutputType( STREAM[ i ].getType() );
      columns.add( new ParquetRowWriter.Column( STREAM[ i ].getName(), type, 20, 4, STREAM[ i ], i ) );
    }
    return columns;
  }

  private Path write( List<ParquetRowWriter.Column> columns, List<Object[]> rows, String compression )
    throws Exception {
    Path target = folder.getRoot().toPath().resolve( "out-" + System.nanoTime() + ".parquet" );
    try ( ParquetRowWriter writer = ParquetRowWriter.open( columns, null ) ) {
      for ( Object[] row : rows ) {
        writer.write( row );
      }
      writer.finish( target, compression, 0 );
      assertEquals( rows.size(), writer.getRowCount() );
    }
    return target;
  }

  private List<Object[]> read( String[] entries, List<ParquetRowReader.Field> fields, boolean includeFilename,
                               long limit ) throws Exception {
    List<Object[]> result = new ArrayList<>();
    try ( Connection duckDb = DuckDB.open( null, null );
          ParquetSources sources = ParquetSources.resolve( entries, new Variables(), duckDb, false,
            new LogChannel( "test" ) );
          ParquetRowReader reader = ParquetRowReader.open( duckDb, sources, fields, true, false, includeFilename,
            limit ) ) {
      Object[] row;
      while ( ( row = reader.next() ) != null ) {
        result.add( row );
      }
    }
    return result;
  }

  private static List<ParquetRowReader.Field> sameTypes() {
    List<ParquetRowReader.Field> fields = new ArrayList<>();
    for ( ValueMetaInterface meta : STREAM ) {
      fields.add( new ParquetRowReader.Field( meta.getName(), meta.clone() ) );
    }
    return fields;
  }

  @Test
  public void everyTypeRoundTripsExactlyIncludingNulls() throws Exception {
    Object[] full = { "Zoë – 東京", 42L, 0.25d, new BigDecimal( "1234567890.1234" ), true,
      new Date( 1_700_000_000_000L ), PRECISE, new byte[] { 0, 1, (byte) 255 } };
    Object[] empty = new Object[ STREAM.length ];
    Path file = write( defaultColumns(), Arrays.asList( full, empty ), "zstd" );

    List<Object[]> rows = read( new String[] { file.toString() }, sameTypes(), false, 0 );

    assertEquals( 2, rows.size() );
    Object[] back = rows.get( 0 );
    assertEquals( "Zoë – 東京", back[ 0 ] );
    assertEquals( 42L, back[ 1 ] );
    assertEquals( 0.25d, (Double) back[ 2 ], 0d );
    assertEquals( new BigDecimal( "1234567890.1234" ), back[ 3 ] );
    assertEquals( true, back[ 4 ] );
    assertEquals( new Date( 1_700_000_000_000L ), back[ 5 ] );
    assertEquals( "timestamps keep microsecond precision", timestamp( 1_700_000_000_123L, 123_456_000 ),
      back[ 6 ] );
    assertArrayEquals( new byte[] { 0, 1, (byte) 255 }, (byte[]) back[ 7 ] );
    for ( Object value : rows.get( 1 ) ) {
      assertNull( value );
    }
  }

  @Test
  public void readsFoldersGlobsAndReportsSourceFileNames() throws Exception {
    Path dir = folder.newFolder( "set" ).toPath();
    Path sub = Files.createDirectories( dir.resolve( "part=2" ) );
    List<ParquetRowWriter.Column> columns = defaultColumns();
    Path a = write( columns, java.util.Collections.singletonList( row( "a", 1 ) ), "snappy" );
    Path b = write( columns, java.util.Collections.singletonList( row( "b", 2 ) ), "snappy" );
    Files.move( a, dir.resolve( "one.parquet" ) );
    Files.move( b, sub.resolve( "two.parquet" ) );

    List<ParquetRowReader.Field> idOnly = new ArrayList<>();
    idOnly.add( new ParquetRowReader.Field( "ID", new ValueMetaInteger( "id" ) ) ); // case-insensitive match

    List<Object[]> fromFolder = read( new String[] { dir.toString() }, idOnly, true, 0 );
    assertEquals( 2, fromFolder.size() );
    assertTrue( fromFolder.stream().anyMatch( r -> ( (String) r[ 1 ] ).endsWith( "two.parquet" ) ) );

    List<Object[]> fromGlob = read( new String[] { dir + "/*.parquet" }, idOnly, false, 0 );
    assertEquals( 1, fromGlob.size() );
    assertEquals( 1L, fromGlob.get( 0 )[ 0 ] );

    assertEquals( 1, read( new String[] { dir.toString() }, idOnly, false, 1 ).size() );
  }

  @Test
  public void convertsBetweenTypesUsingTheFieldFormat() throws Exception {
    ValueMetaString text = new ValueMetaString( "when" );
    List<ParquetRowWriter.Column> columns = new ArrayList<>();
    columns.add( new ParquetRowWriter.Column( "when", "VARCHAR", 0, 0, text, 0 ) );
    columns.add( new ParquetRowWriter.Column( "count", "INTEGER", 0, 0, new ValueMetaString( "count" ), 1 ) );
    Path file = write( columns, java.util.Collections.singletonList( new Object[] { "03/12/2026", "17" } ), null );

    ValueMetaDate date = new ValueMetaDate( "when" );
    date.setConversionMask( "dd/MM/yyyy" );
    List<ParquetRowReader.Field> fields = new ArrayList<>();
    fields.add( new ParquetRowReader.Field( "when", date ) );
    fields.add( new ParquetRowReader.Field( "count", new ValueMetaString( "count" ) ) );
    fields.add( new ParquetRowReader.Field( "count", new ValueMetaBigNumber( "count_big" ) ) );

    Object[] row = read( new String[] { file.toString() }, fields, false, 0 ).get( 0 );
    java.util.Calendar expected = java.util.Calendar.getInstance();
    expected.clear();
    expected.set( 2026, java.util.Calendar.DECEMBER, 3 );
    assertEquals( expected.getTime(), row[ 0 ] );
    assertEquals( "17", row[ 1 ] );
    assertEquals( new BigDecimal( "17" ), row[ 2 ] );
  }

  @Test
  public void rejectsValuesThatDoNotFitAndUnknownColumns() throws Exception {
    List<ParquetRowWriter.Column> columns = new ArrayList<>();
    columns.add( new ParquetRowWriter.Column( "small", "TINYINT", 0, 0, new ValueMetaInteger( "small" ), 0 ) );
    try ( ParquetRowWriter writer = ParquetRowWriter.open( columns, null ) ) {
      writer.write( new Object[] { 300L } );
      fail( "300 does not fit in TINYINT" );
    } catch ( KettleException expected ) {
      assertTrue( expected.getMessage(), expected.getMessage().contains( "does not fit in TINYINT" ) );
    }

    Path file = write( defaultColumns(), java.util.Collections.singletonList( row( "x", 1 ) ), null );
    List<ParquetRowReader.Field> missing = new ArrayList<>();
    missing.add( new ParquetRowReader.Field( "nope", new ValueMetaString( "nope" ) ) );
    try {
      read( new String[] { file.toString() }, missing, false, 0 );
      fail( "unknown column" );
    } catch ( KettleException expected ) {
      assertTrue( expected.getMessage(), expected.getMessage().contains( "Column 'nope' is not in the Parquet files" ) );
    }
  }

  @Test
  public void missingInputFailsUnlessAllowed() throws Exception {
    String[] entries = { folder.getRoot() + "/absent/*.parquet" };
    try ( Connection duckDb = DuckDB.open( null, null ) ) {
      try {
        ParquetSources.resolve( entries, new Variables(), duckDb, false, new LogChannel( "test" ) );
        fail( "missing input must fail" );
      } catch ( KettleException expected ) {
        assertTrue( expected.getMessage().contains( "No Parquet files found" ) );
      }
      try ( ParquetSources sources = ParquetSources.resolve( entries, new Variables(), duckDb, true,
        new LogChannel( "test" ) ) ) {
        assertTrue( sources.isEmpty() );
      }
    }
  }

  @Test
  public void decimalColumnsUseConfiguredPrecisionAndScale() throws Exception {
    List<ParquetRowWriter.Column> columns = new ArrayList<>();
    columns.add( new ParquetRowWriter.Column( "price", "DECIMAL", 10, 2, new ValueMetaNumber( "price" ), 0 ) );
    Path file = write( columns, java.util.Collections.singletonList( new Object[] { 19.995d } ), null );
    try ( Connection duckDb = DuckDB.open( null, null ) ) {
      List<ParquetColumn> schema =
        ParquetColumn.describe( duckDb, java.util.Collections.singletonList( file.toString() ), true, false );
      assertEquals( "DECIMAL(10,2)", schema.get( 0 ).getType() );
    }
    List<ParquetRowReader.Field> fields = new ArrayList<>();
    fields.add( new ParquetRowReader.Field( "price", new ValueMetaBigNumber( "price" ) ) );
    assertEquals( new BigDecimal( "20.00" ), read( new String[] { file.toString() }, fields, false, 0 ).get( 0 )[ 0 ] );
  }

  /**
   * DuckDB 2.0.1's JDBC driver returns the wrong offset for TIMESTAMP WITH TIME ZONE values in the hours after a
   * daylight-saving change in the session time zone. Instants around the US and EU autumn/spring changes must survive
   * a write/read round trip unchanged, whatever the JVM time zone.
   */
  @Test
  public void timestampsSurviveDaylightSavingChanges() throws Exception {
    java.util.TimeZone original = java.util.TimeZone.getDefault();
    String[] instants = { "2026-11-01T05:30:00Z", "2026-11-01T06:30:00Z", "2026-11-01T09:59:59.123456Z",
      "2026-03-08T07:30:00Z", "2026-10-25T00:30:00Z", "2026-10-25T01:30:00Z", "2026-03-29T01:30:00Z" };
    try {
      for ( String zone : new String[] { "America/New_York", "Europe/Berlin", "UTC" } ) {
        java.util.TimeZone.setDefault( java.util.TimeZone.getTimeZone( zone ) );
        ValueMetaTimestamp ts = new ValueMetaTimestamp( "ts" );
        List<ParquetRowWriter.Column> columns = new ArrayList<>();
        columns.add( new ParquetRowWriter.Column( "ts", "TIMESTAMP WITH TIME ZONE", 0, 0, ts, 0 ) );
        List<Object[]> rows = new ArrayList<>();
        for ( String instant : instants ) {
          rows.add( new Object[] { Timestamp.from( java.time.Instant.parse( instant ) ) } );
        }
        Path file = write( columns, rows, null );
        List<ParquetRowReader.Field> fields = new ArrayList<>();
        fields.add( new ParquetRowReader.Field( "ts", new ValueMetaTimestamp( "ts" ) ) );
        List<Object[]> back = read( new String[] { file.toString() }, fields, false, 0 );
        for ( int i = 0; i < instants.length; i++ ) {
          assertEquals( "JVM zone " + zone, java.time.Instant.parse( instants[ i ] ),
            ( (Timestamp) back.get( i )[ 0 ] ).toInstant() );
        }
      }
    } finally {
      java.util.TimeZone.setDefault( original );
    }
  }

  private static Object[] row( String name, long id ) {
    return new Object[] { name, id, null, null, null, null, null, null };
  }
}
