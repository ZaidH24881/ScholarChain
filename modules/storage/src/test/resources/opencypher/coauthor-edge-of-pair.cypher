MATCH (a:Researcher {`~id`: $researcherA})-[e:COAUTHORED_WITH]-(b:Researcher {`~id`: $researcherB})
WHERE a.runId = $runId AND e.runId = $runId AND b.runId = $runId
  AND e.startYear = $windowStartYear AND e.endYear = $windowEndYear
RETURN id(b) AS researcherId, b.name AS name, id(e) AS graphEdgeId, e.window AS windowName,
  e.startYear AS windowStartYear, e.endYear AS windowEndYear,
  e.jointPublicationCount AS jointPublicationCount, e.weight AS weight,
  e.firstYear AS firstCollaborationYear, e.lastYear AS lastCollaborationYear,
  e.coauthorEdgeId AS coauthorEdgeId
LIMIT $limit
