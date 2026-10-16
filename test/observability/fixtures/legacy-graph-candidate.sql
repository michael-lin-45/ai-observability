WITH RECURSIVE chain(trace_id, span_id, parent_span_id, operation_name, depth) AS (
  SELECT trace_id, span_id, parent_span_id, operation_name, 0
  FROM spans
  WHERE system_key = 'mbank-demo' AND operation_name LIKE '%TransferGraph%'
  UNION ALL
  SELECT parent.trace_id, parent.span_id, parent.parent_span_id, parent.operation_name, chain.depth + 1
  FROM chain
  JOIN spans parent
    ON parent.trace_id = chain.trace_id
   AND parent.span_id = chain.parent_span_id
   AND parent.system_key = 'mbank-demo'
  WHERE chain.parent_span_id IS NOT NULL AND chain.depth < 40
)
SELECT candidate.trace_id
FROM chain candidate
WHERE candidate.operation_name LIKE '%L0-DomainRouter%'
  AND EXISTS (
    SELECT 1 FROM spans child
    WHERE child.system_key = 'mbank-demo'
      AND child.trace_id = candidate.trace_id
      AND child.operation_name LIKE '%L1-SubGraphRouter%'
  )
  AND NOT EXISTS (
    SELECT 1 FROM spans slow
    WHERE slow.system_key = 'mbank-demo'
      AND slow.trace_id = candidate.trace_id
      AND slow.duration_ms >= 2000
  )
GROUP BY candidate.trace_id
ORDER BY candidate.trace_id
FETCH FIRST 1 ROW ONLY;
