MATCH p = (a:Researcher {`~id`: $sourceId})-[es:COAUTHORED_WITH*1..3]-(b:Researcher {`~id`: $targetId})
WHERE ALL(e IN relationships(p) WHERE e.runId = $runId
    AND e.startYear = $windowStartYear AND e.endYear = $windowEndYear)
  AND ALL(n IN nodes(p) WHERE n.runId = $runId)
  AND ALL(n IN nodes(p) WHERE size([m IN nodes(p) WHERE m = n]) = 1)
RETURN [n IN nodes(p) | id(n)] AS researcherIds,
  [e IN relationships(p) | id(e)] AS graphEdgeIds,
  [e IN relationships(p) | e.coauthorEdgeId] AS coauthorEdgeIds,
  [e IN relationships(p) | e.weight] AS hopWeights,
  [e IN relationships(p) | e.jointPublicationCount] AS hopJointPublicationCounts,
  [e IN relationships(p) | e.firstYear] AS hopFirstCollaborationYears,
  [e IN relationships(p) | e.lastYear] AS hopLastCollaborationYears,
  length(p) AS pathLength
ORDER BY pathLength ASC
LIMIT $limit
