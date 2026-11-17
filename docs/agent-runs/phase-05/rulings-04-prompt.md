Rulings:

The work order 10 refusal is accepted as a known false positive.
Yes, re-issue work order 10 to a fresh domain-engineer with the integer-setting list it found; it reads ConfigLoader.scala with the Read tool and runs no searches. Narrow sbt tasks only; then you run the full check.
DBLP slice: option A. dataset-engineer writes a human-run script under datasets/scripts that turns the bounded .part file into well-formed XML: decompress, cut at the last complete record, close the root element, keep the DOCTYPE so DBLP’s named entities resolve against the downloaded DTD, write output outside the repository, and print record counts by type. bash -n only; I run it. Then hadoop-engineer adds a --dblp-input option to the local pipeline, with a test.
Both minor findings from the 06–08 review are carry-overs.
One sbt at a time. Do not commit.
