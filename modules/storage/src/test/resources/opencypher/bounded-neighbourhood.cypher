MATCH (r:Researcher {`~id`: $researcherId})-[e:COAUTHORED_WITH]-(n:Researcher)
WHERE 'COAUTHORED_WITH' IN $edgeTypes
  AND r.runId = $runId AND e.runId = $runId AND n.runId = $runId
  AND e.startYear = $windowStartYear AND e.endYear = $windowEndYear
RETURN 'COAUTHORED_WITH' AS edgeType, id(n) AS nodeId, n.name AS label, null AS year,
  null AS doi, id(e) AS graphEdgeId, e.window AS windowName,
  e.startYear AS windowStartYear, e.endYear AS windowEndYear,
  e.jointPublicationCount AS jointPublicationCount, e.weight AS weight,
  e.firstYear AS firstCollaborationYear, e.lastYear AS lastCollaborationYear,
  e.coauthorEdgeId AS coauthorEdgeId
ORDER BY weight DESC, jointPublicationCount DESC, nodeId ASC
LIMIT $limit
UNION ALL
MATCH (r:Researcher {`~id`: $researcherId})-[au:AUTHORED]-(n:Work)
WHERE 'AUTHORED' IN $edgeTypes
  AND r.runId = $runId AND au.runId = $runId AND n.runId = $runId
  AND n.year >= $windowStartYear AND n.year <= $windowEndYear
RETURN 'AUTHORED' AS edgeType, id(n) AS nodeId, n.name AS label, n.year AS year,
  n.doi AS doi, null AS graphEdgeId, null AS windowName,
  null AS windowStartYear, null AS windowEndYear,
  null AS jointPublicationCount, null AS weight,
  null AS firstCollaborationYear, null AS lastCollaborationYear,
  null AS coauthorEdgeId
ORDER BY year DESC, nodeId ASC
LIMIT $limit
