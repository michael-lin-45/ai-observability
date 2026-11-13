package com.observability.process;
import java.time.*;import java.util.*;
/** Bounded declared approvals, no issuer/window/credential. Non-consuming lookup; revocation tombstones retained. */
final class BoundedRawApprovalRegistry {
 enum Install { ADDED, DUPLICATE, FULL, REJECTED }
 private static final class Entry {final RawApprovalLoader.Loaded loaded;boolean revoked;Entry(RawApprovalLoader.Loaded x){loaded=x;}}
 private final int capacity;private final Clock clock;private final boolean testOnly;private final Map<String,Entry> entries=new HashMap<>();
 BoundedRawApprovalRegistry(int capacity,Clock clock,boolean testOnly){if(capacity<1||capacity>32)throw new IllegalArgumentException("RAW_APPROVAL_UNAVAILABLE");this.capacity=capacity;this.clock=Objects.requireNonNull(clock);this.testOnly=testOnly;}
 synchronized Install install(RawApprovalLoader.Loaded value){if(value==null||(!testOnly&&value.snapshot().origin()==RawApprovalLoader.Origin.TEST_ONLY)||!current(value))return Install.REJECTED;String ref=value.snapshot().approvalRef();if(entries.containsKey(ref))return Install.DUPLICATE;if(entries.size()>=capacity)return Install.FULL;entries.put(ref,new Entry(value));return Install.ADDED;}
 synchronized RawApprovalLoader.Loaded lookup(String ref){Entry e=entries.get(ref);return e!=null&&!e.revoked&&current(e.loaded)?e.loaded:null;}
 synchronized boolean revoke(String ref){Entry e=entries.get(ref);if(e==null)return false;e.revoked=true;return true;}
 private boolean current(RawApprovalLoader.Loaded v){Instant now=clock.instant();return !now.isBefore(v.snapshot().notBefore())&&now.isBefore(v.snapshot().approvedUntil())&&now.isBefore(v.snapshot().limits().absoluteDeadline());}
 @Override public String toString(){return "RawApprovalRegistry[DECLARED_METADATA_ONLY]";}
}
