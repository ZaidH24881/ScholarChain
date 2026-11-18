MATCH p = (a:Researcher {`~id`: $sourceId})-[es:COAUTHORED_WITH*1..3]-(b:Researcher {`~id`: $targetId})
WHERE ALL(e IN relationships(p) WHERE e.startYear = $windowStartYear AND e.endYear = $windowEndYear)
RETURN [n IN nodes(p) | id(n)] AS researcherIds,
  [e IN relationships(p) | e.coauthorEdgeId] AS coauthorEdgeIds, length(p) AS pathLength
ORDER BY pathLength ASC
LIMIT $limit
