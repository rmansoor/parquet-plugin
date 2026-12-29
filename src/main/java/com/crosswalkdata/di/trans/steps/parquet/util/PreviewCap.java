package com.crosswalkdata.di.trans.steps.parquet.util;

import org.pentaho.di.core.exception.KettleException;
import org.pentaho.di.trans.step.BaseStep;

/**
 * Caps a Spoon preview of a step whose plugin is not licensed on this machine at {@link PluginLicense#PREVIEW_ROWS}
 * rows (CWDI-162). Licensed runs, and every real run, are never capped: {@link #start} either allows them in full or
 * throws the license refusal.
 */
public final class PreviewCap {

  /** No cap: licensed, or not started. */
  public static final PreviewCap NONE = new PreviewCap( 0 );

  private final int limit;
  private long count;

  private PreviewCap( int limit ) {
    this.limit = limit;
  }

  /**
   * Decides the step's execution at init: {@link #NONE} when licensed, a 100-row cap for a not-licensed preview (and
   * logs why), or throws the refusal for anything else.
   */
  public static PreviewCap start( BaseStep step ) throws KettleException {
    if ( PluginLicense.forStep( step, true ) == PluginLicense.Allowance.CAPPED ) {
      step.logBasic( PluginLicense.previewNotice( step.getStepname() ) );
      return new PreviewCap( PluginLicense.PREVIEW_ROWS );
    }
    return NONE;
  }

  /** True when one more row may pass (and counts it); always true without a cap. */
  public boolean admit() {
    if ( limit == 0 ) {
      return true;
    }
    if ( count >= limit ) {
      return false;
    }
    count++;
    return true;
  }

  /** True once a capped preview has passed its last row. */
  public boolean reached() {
    return limit > 0 && count >= limit;
  }

  public boolean capped() {
    return limit > 0;
  }
}
