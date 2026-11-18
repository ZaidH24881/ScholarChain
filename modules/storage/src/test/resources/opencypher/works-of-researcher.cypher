MATCH (r:Researcher {`~id`: $researcherId})-[au:AUTHORED]-(w:Work)
WHERE r.runId = $runId AND au.runId = $runId AND w.runId = $runId
  AND w.year >= $windowStartYear AND w.year <= $windowEndYear
RETURN id(w) AS workId, w.name AS title, w.year AS year, w.doi AS doi
ORDER BY year DESC, workId ASC
LIMIT $limit
