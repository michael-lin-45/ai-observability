package com.observability.repository;

import com.observability.model.DisplayConfigRecord;

public interface DisplayConfigInsert {
    boolean insertIfAbsent(DisplayConfigRecord record);
}
