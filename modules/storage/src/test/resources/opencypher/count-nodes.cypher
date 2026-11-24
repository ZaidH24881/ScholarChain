MATCH (n)
WHERE n.runId = $runId
RETURN count(n) AS elementCount
