package com.observability.lifecycle.spi;

/** Converts one framework callback/Rail/interceptor event without classifying business outcome. */
@FunctionalInterface
public interface LifecycleSourceAdapter<S> {
    LifecycleEvent adapt(S sourceEvent);
}
