MATCH (r:Researcher {`~id`: $researcherId})-[:AUTHORED]-(w:Work)
WHERE w.year >= $windowStartYear AND w.year <= $windowEndYear
RETURN id(w) AS workId, w.name AS title, w.year AS year, w.doi AS doi
ORDER BY year DESC, workId ASC
LIMIT $limit
