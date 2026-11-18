MATCH (r:Researcher {`~id`: $researcherId})-[e:COAUTHORED_WITH]-(c:Researcher)
WHERE r.runId = $runId AND e.runId = $runId AND c.runId = $runId
  AND e.startYear = $windowStartYear AND e.endYear = $windowEndYear
RETURN id(c) AS researcherId, c.name AS name, id(e) AS graphEdgeId, e.window AS windowName,
  e.startYear AS windowStartYear, e.endYear AS windowEndYear,
  e.jointPublicationCount AS jointPublicationCount, e.weight AS weight,
  e.firstYear AS firstCollaborationYear, e.lastYear AS lastCollaborationYear,
  e.coauthorEdgeId AS coauthorEdgeId
ORDER BY weight DESC, jointPublicationCount DESC, researcherId ASC
LIMIT $limit
