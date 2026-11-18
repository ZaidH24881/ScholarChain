MATCH (r:Researcher)
WHERE r.normalizedName = $normalizedName
RETURN id(r) AS researcherId, r.name AS name, r.normalizedName AS normalizedName,
  r.mentionCount AS mentionCount
ORDER BY mentionCount DESC, researcherId ASC
LIMIT $limit
