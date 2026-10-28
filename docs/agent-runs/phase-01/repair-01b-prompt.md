 Use the factory-engineer agent to apply Phase 1 repair 01b, fixing the code-reviewer findings in                                  
  docs/agent-runs/phase-01/repair-01-review.md:                                                                                     
                                                                                                                                    
  Major: in check_target, run the non-roster deny before the generated-scratch exception. Narrow the scratch patterns (/target/ and 
  similar) so they cannot match any path under src/, docs/, .claude/, or another owner’s module. Add probes: general-purpose        
  writing to docs/agent-runs/phase-02/target/notes.md is blocked, and domain-engineer writing                                       
  modules/hadoop/src/main/scala/target/X.scala is blocked.                                                                          
  Minor: refuse any allowlisted absolute command path containing a .. segment. Add a probe.                                         
  Minor: block python3 -m runpy <path>, ruby -r <path>, and PATH= or PATH prepending to non-approved directories when they point at 
  files outside approved script locations. Add probes. Whatever stays uncatchable goes into limitation 10.                          
  Minor: document the factory-engineer self-repair liveness issue (a broken roster block fails closed and needs a manual human      
  repair) as a known limitation. Do not change the logic.                                                                           
  Use the Edit tool for all edits; do not edit through python heredocs or shell redirection. Run the validator and the hook tests.  
  Show the complete diff, test results, and validation output. Do not commit. Stop for ratification.

## Orchestrator additions (as sent to factory-engineer)
  - Both write routes for the major finding. The new probes must cover a shell redirect and a Write-tool write, so the fix lands in
    guard-paths.sh too if the same ordering problem is there.
  - Legitimate build output must still work. For example, domain-engineer running rm -rf target in its own module stays allowed. The
    report must list exactly which scratch paths are still allowed, and for whom.
  - Related flags for the interpreter fix. Besides python3 -m runpy and ruby -r, it should cover flags that load a file, such as
    node -r, node --require, ruby -I and perl -I, plus env PATH= and export PATH= forms. It needs allowed probes showing ordinary
    uses like python3 -m json.tool still work.
  - Report contents. The new limitation 10 text and the new liveness limitation text, word for word, plus full validator and
    hook-test output, with the long validator output trimmed to every non-PASS line and every new probe.
