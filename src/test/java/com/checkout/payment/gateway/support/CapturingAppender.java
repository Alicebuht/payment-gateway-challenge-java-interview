package com.checkout.payment.gateway.support;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;

public final class CapturingAppender extends ListAppender<ILoggingEvent> {

  /** Uses the same monitor as AppenderBase.doAppend when copying captured events. */
  public synchronized List<ILoggingEvent> snapshot() {
    return List.copyOf(list);
  }
}