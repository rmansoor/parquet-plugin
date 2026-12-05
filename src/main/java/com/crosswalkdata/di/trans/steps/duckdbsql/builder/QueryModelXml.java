package com.crosswalkdata.di.trans.steps.duckdbsql.builder;

import org.pentaho.di.core.Const;
import org.pentaho.di.core.xml.XMLHandler;
import org.w3c.dom.Document;
import org.w3c.dom.Node;

import java.util.Locale;

/**
 * Saves the visual query builder's model with the step, so the builder reopens where it was left. Source columns are
 * not saved: the builder reads them again when it opens.
 */
public final class QueryModelXml {

  private static final String ROOT = "query_builder";

  private QueryModelXml() {
  }

  public static String toXml( QueryModel m ) {
    StringBuilder x = new StringBuilder( "<" + ROOT + ">" );
    for ( QueryModel.Source s : m.sources ) {
      x.append( "<source>" ).append( tag( "alias", s.alias ) ).append( tag( "type", s.type.name() ) )
        .append( tag( "location", s.location ) ).append( "</source>" );
    }
    for ( QueryModel.Join j : m.joins ) {
      x.append( "<join>" ).append( tag( "type", j.type.name() ) ).append( tag( "right", j.right ) );
      for ( String[] k : j.keys ) {
        x.append( "<key>" ).append( tag( "left", k[ 0 ] ) ).append( tag( "right", k[ 1 ] ) ).append( "</key>" );
      }
      x.append( "</join>" );
    }
    for ( QueryModel.Output o : m.outputs ) {
      x.append( "<output>" ).append( tag( "column", o.column ) ).append( tag( "aggregate", o.aggregate.name() ) )
        .append( tag( "expression", o.expression ) ).append( tag( "name", o.name ) ).append( "</output>" );
    }
    for ( QueryModel.Filter f : m.filters ) {
      x.append( "<filter>" ).append( tag( "or", f.or ? "Y" : "N" ) ).append( tag( "column", f.column ) )
        .append( tag( "operator", f.operator == null ? null : f.operator.name() ) ).append( tag( "value", f.value ) )
        .append( "</filter>" );
    }
    for ( QueryModel.Sort s : m.sorts ) {
      x.append( "<sort>" ).append( tag( "column", s.column ) ).append( tag( "descending", s.descending ? "Y" : "N" ) )
        .append( "</sort>" );
    }
    x.append( tag( "distinct", m.distinct ? "Y" : "N" ) ).append( tag( "limit", String.valueOf( m.limit ) ) );
    return x.append( "</" ).append( ROOT ).append( ">" ).toString();
  }

  /** The saved model, or null when there is none or it can't be read. */
  public static QueryModel parse( String xml ) {
    if ( Const.isEmpty( xml ) ) {
      return null;
    }
    try {
      Document doc = XMLHandler.loadXMLString( xml );
      Node root = XMLHandler.getSubNode( doc, ROOT );
      if ( root == null ) {
        return null;
      }
      QueryModel m = new QueryModel();
      for ( Node n : XMLHandler.getNodes( root, "source" ) ) {
        m.sources.add( new QueryModel.Source( value( n, "alias" ),
          enumOf( QueryModel.SourceType.class, value( n, "type" ), QueryModel.SourceType.PARQUET ), value( n, "location" ) ) );
      }
      for ( Node n : XMLHandler.getNodes( root, "join" ) ) {
        QueryModel.Join j = new QueryModel.Join(
          enumOf( QueryModel.JoinType.class, value( n, "type" ), QueryModel.JoinType.INNER ), value( n, "right" ) );
        for ( Node k : XMLHandler.getNodes( n, "key" ) ) {
          j.keys.add( new String[] { value( k, "left" ), value( k, "right" ) } );
        }
        m.joins.add( j );
      }
      for ( Node n : XMLHandler.getNodes( root, "output" ) ) {
        QueryModel.Output o = new QueryModel.Output( value( n, "column" ),
          enumOf( QueryModel.Aggregate.class, value( n, "aggregate" ), QueryModel.Aggregate.NONE ), value( n, "name" ) );
        o.expression = value( n, "expression" );
        m.outputs.add( o );
      }
      for ( Node n : XMLHandler.getNodes( root, "filter" ) ) {
        m.filters.add( new QueryModel.Filter( "Y".equals( value( n, "or" ) ), value( n, "column" ),
          QueryModel.Operator.of( value( n, "operator" ) ), value( n, "value" ) ) );
      }
      for ( Node n : XMLHandler.getNodes( root, "sort" ) ) {
        m.sorts.add( new QueryModel.Sort( value( n, "column" ), "Y".equals( value( n, "descending" ) ) ) );
      }
      m.distinct = "Y".equals( XMLHandler.getTagValue( root, "distinct" ) );
      m.limit = Const.toLong( XMLHandler.getTagValue( root, "limit" ), 0 );
      return m;
    } catch ( Exception e ) {
      return null;
    }
  }

  private static String tag( String name, String value ) {
    return XMLHandler.addTagValue( name, value, false );
  }

  private static String value( Node n, String tag ) {
    return XMLHandler.getTagValue( n, tag );
  }

  private static <E extends Enum<E>> E enumOf( Class<E> type, String name, E fallback ) {
    try {
      return name == null ? fallback : Enum.valueOf( type, name.trim().toUpperCase( Locale.ROOT ) );
    } catch ( IllegalArgumentException e ) {
      return fallback;
    }
  }
}
