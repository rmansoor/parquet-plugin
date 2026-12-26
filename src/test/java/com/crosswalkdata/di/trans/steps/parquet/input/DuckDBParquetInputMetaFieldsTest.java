package com.crosswalkdata.di.trans.steps.parquet.input;

import org.junit.Assume;
import org.junit.BeforeClass;
import org.junit.Test;
import org.pentaho.di.core.KettleClientEnvironment;
import org.pentaho.di.core.row.RowMeta;
import org.pentaho.di.core.row.RowMetaInterface;
import org.pentaho.di.core.row.ValueMetaInterface;
import org.pentaho.di.core.row.value.ValueMetaString;
import org.pentaho.di.core.variables.VariableSpace;
import org.pentaho.di.core.variables.Variables;
import org.pentaho.di.repository.Repository;
import org.pentaho.di.trans.step.StepMeta;
import org.pentaho.metastore.api.IMetaStore;

import java.lang.reflect.Method;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;

/**
 * CWDI-473: the fields the step declares, through each way Kettle asks for them. From Kettle 11.1, TransMeta asks
 * through getFields(Bowl, ...), and BaseStepMeta's version of it declares nothing.
 *
 * Written with reflection so it compiles on every Kettle line; the Bowl case runs only where Bowl exists.
 */
public class DuckDBParquetInputMetaFieldsTest {

  // The configured fields (column "name" renamed "customer"), then the file name field.
  private static final String[] EXPECTED = { "id", "customer", "source_file" };
  private static final int[] EXPECTED_TYPES = { ValueMetaInterface.TYPE_INTEGER, ValueMetaInterface.TYPE_STRING,
    ValueMetaInterface.TYPE_STRING };

  @BeforeClass
  public static void init() throws Exception {
    KettleClientEnvironment.init();
  }

  private static DuckDBParquetInputMeta meta() {
    DuckDBParquetInputMeta m = new DuckDBParquetInputMeta();
    m.setDefault();
    m.setFileNames( new String[] { "/data/orders.parquet" } );
    m.setFields( new DuckDBParquetInputField[] {
      new DuckDBParquetInputField( "id", "id", ValueMetaInterface.TYPE_INTEGER ),
      new DuckDBParquetInputField( "name", "customer", ValueMetaInterface.TYPE_STRING ) } );
    m.setIncludeFilename( true );
    m.setFilenameField( "source_file" );
    return m;
  }

  private static RowMetaInterface input() {
    RowMetaInterface row = new RowMeta();
    row.addValueMeta( new ValueMetaString( "ignored" ) ); // an input step starts a new stream
    return row;
  }

  private static void assertDeclared( RowMetaInterface row ) {
    assertEquals( Arrays.asList( EXPECTED ), Arrays.asList( row.getFieldNames() ) );
    for ( int i = 0; i < EXPECTED_TYPES.length; i++ ) {
      assertEquals( EXPECTED[ i ], EXPECTED_TYPES[ i ], row.getValueMeta( i ).getType() );
    }
  }

  @Test
  public void declaresItsFields() throws Exception {
    RowMetaInterface row = input();
    meta().getFields( row, "parquet", null, null, new Variables(), null, null );
    assertDeclared( row );
  }

  @Test
  public void declaresItsFieldsWhenAskedWithABowl() throws Exception {
    Class<?> bowl;
    try {
      bowl = Class.forName( "org.pentaho.di.core.bowl.Bowl" );
    } catch ( ClassNotFoundException e ) {
      bowl = null;
    }
    Assume.assumeNotNull( bowl );
    Method withBowl;
    try {
      withBowl = DuckDBParquetInputMeta.class.getMethod( "getFields", bowl, RowMetaInterface.class, String.class,
        RowMetaInterface[].class, StepMeta.class, VariableSpace.class, Repository.class, IMetaStore.class );
    } catch ( NoSuchMethodException e ) {
      withBowl = null; // Kettle 10.2 has Bowl, but steps aren't asked with it there
    }
    Assume.assumeNotNull( withBowl );
    Object defaultBowl = Class.forName( "org.pentaho.di.core.bowl.DefaultBowl" ).getMethod( "getInstance" ).invoke( null );

    RowMetaInterface row = input();
    withBowl.invoke( meta(), defaultBowl, row, "parquet", null, null, new Variables(), null, null );
    assertDeclared( row );
  }
}
