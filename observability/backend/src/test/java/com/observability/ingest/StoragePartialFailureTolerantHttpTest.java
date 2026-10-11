package com.observability.ingest;

import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {
    "spring.datasource.url=jdbc:h2:mem:sto-true;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
    "observability.ingest.partial-failure-tolerant=true"
})
class StoragePartialFailureTolerantHttpTest extends StoragePartialFailureHttpTest { }
