package com.observability.dto;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.observability.model.AlertRule;

import java.util.List;

/** Keeps the rule definition flat while adding assigned evaluation state. */
public record AlertRuleListEntry(@JsonUnwrapped AlertRule configuration,
                                 List<AlertRuleSystemStateView> systemStates) {
}
