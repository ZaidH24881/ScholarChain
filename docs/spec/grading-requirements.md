Baseline submission
A baseline submission must satisfy all of the following:

The repository builds with sbt clean check from a clean checkout.
The agentic constitution and ownership rules are present and validated.
DBLP plus at least three additional datasets are represented in the manifest and actual bounded pipeline.
Hadoop MapReduce parses and normalizes real records.
Entity resolution produces evaluated decisions.
Spark creates the coauthorship graph and computes at least distinct coauthor count, weighted degree, team-size statistics, connected components, communities, one bridge measure, and k-core or a justified equivalent.
Neptune stores and answers graph queries.
DynamoDB stores run or query state.
S3 Vectors stores and retrieves real embeddings.
At least three independently deployable runtime services exist.
A runtime query produces an answer with evidence IDs.
Unsupported claims are rejected or labeled.
Terraform creates the required environment or a documented instructor-approved subset.
Source-controlled scripts reproduce build, test, Terraform planning, approved deployment, smoke testing, bounded data processing, experiment execution, evidence archiving, and cleanup.
At least one elastic scale-out and scale-in event is measured.
The README contains reproducible commands.
The final report explains design decisions, results, failures, costs, and limitations.
Merely submitting agent definitions, prompts, diagrams, or generated stubs is not a baseline implementation.

Minimum acceptance criteria
The core grade is zero when the central application is absent or nonfunctional. The following are central:

Real DBLP records are processed.
At least three additional real datasets are linked.
Hadoop MapReduce performs the initial distributed processing.
Spark consumes Hadoop outputs and performs graph analytics.
The graph is loaded into Neptune.
Operational state is stored in DynamoDB.
Embeddings are stored and queried in S3 Vectors.
Runtime services execute a graph plus vector RAG workflow.
The LLM returns evidence-backed claims.
Terraform defines the deployed environment.
Source-controlled automation reproduces validation, planning, deployment, bounded pipeline execution, smoke testing, experiment execution, evidence archiving, and cleanup.
Elastic behavior is instrumented and demonstrated.
The controlled reference-style agentic workflow generates and validates the deliverables.
The project can be built and explained by the submitting student or team.
Final report structure
The final report should use coherent paragraphs and include at least these sections:

Problem and motivation.
The three collaboration research questions and required metrics.
Dataset selection and licenses.
Agentic software factory architecture.
Authority and ownership design.
Human gates and repair loops.
Hadoop pipeline.
Entity-resolution method and evaluation.
Spark coauthorship graph, collaboration metrics, paths, communities, bridge analysis, and temporal analytics.
Storage architecture.
S3 Vectors and optional OpenSearch design.
Runtime collaboration-analysis agents.
Microservice architecture and API.
Terraform architecture.
Build, deployment, experiment, and reproduction automation.
Security and threat model.
Elasticity experiments.
Retrieval and answer evaluation.
Agentic factory evaluation.
Cost analysis.
Failures and incident analysis.
Threats to validity.
Limitations.
Lessons learned.
Reproduction and cleanup instructions.
The report must explain why each major technology is used. A catalog of AWS product descriptions is not an architecture argument.

Demonstration requirements
The final demonstration must show the following without relying only on prerecorded screenshots:

Private repository structure.
Agent ownership map.
At least one agent role file.
A dangerous-command hook safely blocking a probe.
A test-stop hook or equivalent deterministic gate.
A phase report and repair record.
A clean sbt check result.
A dataset manifest and actual source samples.
Hadoop job execution evidence and counters.
Spark job execution evidence and graph outputs.
Neptune graph query.
DynamoDB run or query record.
S3 Vectors query returning source pointers.
A complete user query through the API.
Evidence and explain endpoints for the answer.
Claim verification behavior, including one unsupported claim test.
Reproduction scripts, agent replay instructions, and a clean-checkout bounded run.
Terraform plan or deployed-resource evidence.
CloudWatch elasticity dashboard.
Scale-out and scale-in evidence.
One failure and recovery example.
Cleanup or resource inventory evidence.
Students must be able to explain any agent-generated file selected by the instructor or TA.Submission logistics
Submission deadline: Wednesday, November 25, 2026 at 11PM CST.

The submission should include:

URL of the private repository.
Final tag and commit SHA created before the deadline.
Every agent definition used by the project under .claude/agents/.
CLAUDE.md, docs/agents.md, .claude/settings.json, all hooks, all project commands, and .mcp.json with no secret values.
Detailed Reproducing the agentic workflow instructions in the README, including how to start Claude Code, validate the agent system, invoke each required agent through the orchestrator, replay at least one bounded phase, run test and review gates, and compare reproduced evidence with the archived run.
Phase prompts, agent reports, test reports, review reports, human gates, repair records, and accepted commit hashes under docs/agent-runs/.
Link to the demonstration video.
Link to the deployed application when the deployment is still available.
Link to the final report.
Link to archived experiment results.
Resource inventory and planned cleanup date.
Any instructor-approved deviations.
Only the latest commit or submitted tag created before Wednesday, November 25, 2026 at 11PM CST will be graded unless the instructor states otherwise. A late commit does not become timely because an agent started generating it earlier.