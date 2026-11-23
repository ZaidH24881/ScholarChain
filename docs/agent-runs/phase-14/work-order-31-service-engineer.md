# Work order 31: service-engineer, required startup configuration in image-standin mode (ruling F3 item 3). Read-only.

Authority: docs/agent-runs/phase-14/human-rulings.md, "Ruling F3". The Fargate task exits 1 within 3 s with "Missing required configuration 'models.embedding-model-version' (blank or CHANGE_ME)". The local container check passed only because `docker run` supplied variables by hand: see docs/agent-runs/phase-14/local-container-check.md and human-local-container-check.txt. infra-engineer is fixing the task definition in parallel (work order 32). Your list is the cross-check, so derive it from code only.

## Tasks (read-only; edit no file)
1. Trace the services startup path (Main.prepare and startWith, StartupDeps, LateRuntime, ConfigLoader, ServingConfig, RuntimeConfig.load, and anything they call) in image-standin mode. List every configuration key that refuses blank, CHANGE_ME or a missing value at startup, before or after the listener binds. For each key give:
   - the HOCON path and the environment variable that binds it (reference.conf);
   - file:line of the refusal;
   - whether it is fatal before the listener binds (exit 1) or makes /readyz 503 afterwards;
   - whether a default in reference.conf already satisfies it.
2. List every other startup check that could refuse in Fargate, with file:line:
   - the prompts dir;
   - the data root, data index and baked-file verification;
   - the audit root (/tmp);
   - model IDs (synthesis, embedding provider, model, version) and whether they must match the baked vector data's embedding model version (where that check lives);
   - secrets that must be present at startup versus only at query time (the Anthropic and Voyage keys, the API auth token), and how they are read (env names);
   - file permissions and the user;
   - ports;
   - anything that reaches the network at startup (AWS SDK clients in image-standin mode?).
3. Give the exact dev value each key needs where the code or the baked data fixes it. In particular, find where the embedding provider, model and version are recorded in the baked run and stand-in store (target/rag-store-p14 metadata and the data index, read only), and whether the service compares them at startup. The rebuild log reported provider=voyage, model=voyage-4-lite, version=ems1-8904872500bf63ee.
4. Report the list as a table (key, env var, required?, fatal or readyz, dev value or source, file:line). Use Read and single-pattern `rg -F`. Do not run sbt and do not run scripts. A refusal ends that line of work.
