MATCH (r:Researcher {`~id`: $researcherId})
WHERE r.runId = $runId
RETURN id(r) AS researcherId, r.name AS name, r.normalizedName AS normalizedName,
  r.mentionCount AS mentionCount
LIMIT 1
