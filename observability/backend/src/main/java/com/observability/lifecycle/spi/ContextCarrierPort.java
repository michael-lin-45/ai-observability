package com.observability.lifecycle.spi;

import java.util.Map;

/** Minimal propagation port for trace/session/turn/operation/attempt/event identity. */
public interface ContextCarrierPort {
    Map<String, String> capture();

    void inject(Map<String, String> carrier);
}
