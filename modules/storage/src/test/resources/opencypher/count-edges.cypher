MATCH ()-[e]->()
WHERE e.runId = $runId
RETURN count(e) AS elementCount
