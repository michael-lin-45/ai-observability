package com.observability.metrics.catalog;

import java.util.Set;

/** Versioned key-level disposition for one semantic mapping profile. */
public record GovernedKeyGroups(
        Set<String> inventory,
        Set<String> mask,
        Set<String> drop,
        Set<String> retain) {

    public GovernedKeyGroups {
        inventory = inventory == null ? Set.of() : Set.copyOf(inventory);
        mask = mask == null ? Set.of() : Set.copyOf(mask);
        drop = drop == null ? Set.of() : Set.copyOf(drop);
        retain = retain == null ? Set.of() : Set.copyOf(retain);
    }

    public Action classify(String key) {
        if (key == null || !key.startsWith("openjiuwen.")) {
            return Action.UNMANAGED;
        }
        if (mask.contains(key)) {
            return Action.MASK;
        }
        if (drop.contains(key)) {
            return Action.DROP;
        }
        if (retain.contains(key)) {
            return Action.RETAIN;
        }
        return Action.UNCLASSIFIED;
    }

    public enum Action {
        MASK,
        DROP,
        RETAIN,
        UNCLASSIFIED,
        UNMANAGED
    }
}
