# Instructor guidance on reduced scales (CS441 ScholarChain)

Source: the instructor's public replies in the course Microsoft Teams channel (November 2026).
Per the instructor's course communication policy (reproduced below), course questions and
answers are posted publicly so that all students receive consistent information. These replies
are applied here as course-wide guidance. No individual request was sent for this project.
Classmates' names are replaced with [classmate].

## Guidance applied in this project
- ER gold set: a minimum of 170 manually reviewed pairs instead of 200, with the selection
  method, the positive/negative balance and the effect on reliability documented.
- Integrated run on real DBLP data at about 10,000 and 50,000 works instead of 100,000,
  comparing execution time, resource use and cost.
- S3 Vectors: up to 10,000 real vectors, with generation, actual count, ingestion and
  retrieval demonstrated.
- LLM adjudication: the Anthropic API is acceptable if the Bedrock quota is not raised in time;
  the integration stays configurable, and the full adjudication workflow must be tested, not
  only abstention.
- The $25 limit covers all AWS usage (including usage paid by credits) and external API costs.
- Priority: a working end-to-end cloud deployment over additional local optimization.
- The final report documents original requirements, actual sizes, reasons for reductions,
  AWS costs, execution times and limitations, and distinguishes local, fixture-based and
  real-data AWS results.

## Course communication policy (verbatim)

Course Communication Policy: Public Questions Belong in Teams Channels

Please remember that private Teams chats and email should be reserved for private or personal
matters that are not appropriate for public discussion. All other questions related to the
course, including homework, projects, exams, deadlines, grading policies, technical issues, and
course materials, must be posted in the appropriate Microsoft Teams channel. There are several
important reasons for this policy.

1. Other students may have the same questions and can benefit from the answers.
2. Posting questions publicly avoids repetitive private conversations and ensures that everyone receives consistent information.
3. Course discussions become searchable resources that students can consult throughout the semester.
4. Sharing questions and answers promotes collaboration and makes our course communication more efficient.

Going forward, when I receive a course-related question privately that belongs in a Teams
channel, I will respond with a link to this announcement rather than answering the question
individually.

Please post your question in the appropriate channel, where I can respond for everyone's benefit.
Remember, if your question is genuinely personal or involves confidential information, private
communication remains entirely appropriate.

Thank you for helping keep our course communication organized, transparent, and useful to everyone.

## Instructor replies in the channel (verbatim)

### Reply 1 (to a classmate requesting a 168-pair gold set, up to 10,000 vectors, and a ~100k-work bounded run)

Your proposed reductions are conditionally approved, provided that they do not compromise the
essential functionality of ScholarChain or prevent meaningful evaluation of its performance and
scalability. For the three items, please observe the following requirements.
Entity-resolution gold set: The 168 manually reviewed pairs are acceptable instead of 200.
However, explain how the pairs were selected, ensure that they represent meaningful positive and
negative matches, and discuss how the smaller sample affects the reliability of your evaluation.
S3 Vectors ingestion: You may use up to 10,000 vectors or fewer if your bounded real-data subset
produces fewer meaningful units. Report the actual number of vectors, explain how they were
generated, and demonstrate that vector ingestion and retrieval work correctly. A smaller dataset
should not be used as an excuse to skip the required functionality.
Integrated functional run: A bounded DBLP subset targeting 100,000 works is acceptable. Further
reductions are permitted if justified by actual AWS costs or execution constraints. However, the
integrated pipeline must operate on real data, and your report must distinguish between
functionality demonstrated on fixture data and functionality validated on the real dataset.
Your final report must document the original requirements, actual experiment sizes, reasons for
any reductions, AWS costs, execution times, and limitations of the resulting evaluation. Where
possible, include measurements at multiple dataset sizes to demonstrate how performance changes
as the workload grows.

Remember that the $25 AWS spending limit remains in effect. Please configure AWS Budgets alerts,
monitor your expenses, and terminate unnecessary resources after your experiments. Since AWS
charges are based on actual resource consumption, careful monitoring will help you avoid
unexpected costs.

Finally, approval to reduce experimental scale does not mean that the original requirements have
been eliminated or that full credit is guaranteed. Your evaluation will depend on the
correctness, completeness, experimental evidence, and quality of your analysis. A well-executed
experiment on a smaller dataset is preferable to an expensive experiment that produces incomplete
or unreliable results.

### Reply 2 (to [classmate], who requested 10.5k/50k works, 10,000 vectors, and a $30 budget)

[classmate], thank you for the detailed update. You have made substantial progress, particularly
by successfully deploying the full stack, processing real DBLP data, completing 40 live
evaluation questions, and tearing down the infrastructure afterward. Your proposed scale
adjustments are approved, subject to the following conditions.
Integrated run: Using approximately 10,500 and 50,000 DBLP works instead of 100,000 is
acceptable. Comparing performance at two different scales is particularly useful because it
provides evidence of scalability rather than simply demonstrating functionality at one dataset
size. Please document the execution times, resource utilization, and performance differences.
S3 Vectors: Up to 10,000 real vectors using voyage-4-lite is acceptable. Report the actual number
of vectors and demonstrate that ingestion and retrieval operate correctly.
ER gold set: Your 200 reviewed pairs are close to the original requirement, although only 194
have definitive labels. Please try to resolve the remaining six pairs if practical. Otherwise,
document the ambiguity and explain how AI-assisted reviews were independently validated.
Regarding the budget, I appreciate your careful cost tracking and your efforts to minimize AWS
expenses. However, I would prefer to maintain the $25 spending limit consistently across the
class rather than encourage students to spend additional personal funds.

You have already demonstrated that your integrated system operates on real data. For the
remaining experiments, prioritize those that provide the strongest evidence of correctness,
scalability, and elasticity within the available budget. A smaller but carefully designed
elasticity experiment is acceptable, provided that you explain the experimental setup, results,
and limitations.

Please document all costs, dataset sizes, experimental results, and any functionality that could
not be fully evaluated because of resource constraints. Remember that the objective is to
demonstrate your understanding of cloud computing principles and your ability to design, deploy,
and evaluate a working distributed application, not to see who can generate the largest AWS
bill. Cloud elasticity is a wonderful feature, but unfortunately, the bill is elastic too!

Your final evaluation will consider the technical quality of your implementation, the evidence
you provide, and the rigor of your analysis, rather than simply the size of the datasets or the
amount spent.

### Reply 3 (to [classmate], who asked whether AWS credits count toward the $25 cap)

Hi [classmate], the same flexibility regarding experimental scale applies to your project,
provided that the essential ScholarChain functionality is implemented and evaluated on real data.
Your proposed adjustments are approved, subject to the following conditions.
Integrated experiment: running the pipeline on approximately 10,500 and 50,000 DBLP works instead
of 100,000 is acceptable. Comparing performance at two dataset sizes will provide useful evidence
of scalability. Please report execution times, resource utilization, and performance differences.
S3 Vectors: using up to 10,000 real vectors with voyage-4-lite is acceptable. Document the actual
number of vectors, how they were generated, and demonstrate successful ingestion and retrieval.
Elasticity experiment: a smaller, carefully designed experiment is acceptable, provided that it
demonstrates meaningful changes in workload and resource utilization. Explain the experimental
setup, measurements, results, and limitations.
Entity-resolution gold set: Your previously approved 168 manually reviewed pairs remain
acceptable. Please document how they were selected and how the reduced sample size affects the
evaluation.
Regarding AWS credits, the $25 limit applies to the actual cost of cloud services and external
APIs used for the project, including usage covered by AWS credits. In other words, credits can
offset what you pay, but they do not increase the permitted resource consumption. This ensures a
consistent spending and resource budget across the class. Please track usage costs before credits
are applied, as well as your actual charges, including Anthropic and Voyage expenses.

Passing a Terraform deployment and infrastructure smoke test does not establish that the
application works end to end. You still need to start the live service, verify its HTTP
endpoints, execute the data pipeline on real DBLP records, and demonstrate the required
functionality. Prioritize these tasks before conducting additional scalability experiments.

Finally, please monitor your AWS usage closely and terminate Neptune, EMR, ECS, and other
billable resources when they are no longer needed. AWS billing information may be delayed, so a
displayed balance of $0 does not necessarily mean that no resources have been consumed.
Your final evaluation will be based on the correctness and completeness of your implementation,
the quality of your experiments, and the rigor of your analysis, rather than simply the size of
the datasets or the amount of money spent.

### Reply 4 (to [classmate], at Phase 5 with no AWS deployment yet, asking about Bedrock)

Hi [classmate], your progress on the local MapReduce pipeline is encouraging, particularly the
successful processing of real DBLP data. However, successful local execution does not replace
the required AWS deployment and end-to-end evaluation. Your proposed scale adjustments are
conditionally approved, subject to the following requirements.
Integrated experiment: running the pipeline on approximately 10,000 and 50,000 DBLP works instead
of 100,000 is acceptable. Compare execution times, resource utilization, costs, and performance
differences using real data.
S3 Vectors: up to 10,000 real vectors, or fewer if your bounded dataset produces fewer meaningful
units, is acceptable. Document their generation, actual count, and successful ingestion and
retrieval.
Entity-resolution gold set: a min of 170 manually reviewed pairs is acceptable instead of 200.
Explain the selection methodology, balance of positive and negative examples, and implications
for evaluation reliability.
Regarding Bedrock, using the Anthropic API directly is acceptable if your AWS quota increase is
not approved in time. Keep the model integration configurable so that Bedrock can be used when
available. Document the alternative model, API, and associated costs. All AWS resource
consumption, including usage covered by credits, and external API costs count toward the $25
project limit.

Demonstrating that the system abstains when LLM adjudication is unavailable is appropriate, but
it does not replace testing the complete adjudication workflow. You should make a reasonable
effort to demonstrate this functionality through the approved alternative API. The following
next steps are required, in priority order.
Complete Phase 5, including entity resolution, and validate its correctness using your manually
reviewed gold set.
Upgrade your AWS account to the Paid Plan and confirm access to the AWS services required by
ScholarChain. Continue pursuing the Bedrock quota increase, but use the approved alternative API
if necessary.
Deploy the application infrastructure on AWS and verify that Terraform provisioning, service
startup, networking, and HTTP endpoints work correctly.
Execute a complete end-to-end pipeline on a small real DBLP dataset. Verify that data processing,
entity resolution, storage, vector retrieval, and application functionality operate together
successfully.
Test the LLM adjudication workflow using Bedrock or the approved Anthropic API. Also verify that
the system abstains correctly when adjudication cannot be completed.
Conduct the integrated experiments at approximately 10,000 and 50,000 works, recording execution
times, resource consumption, costs, and performance differences.
Complete the bounded S3 Vectors and elasticity experiments. Demonstrate actual ingestion and
retrieval, and measure the system's response to changes in workload within your available budget.
Prepare the final report with the experimental methodology, actual dataset sizes, results, cost
breakdown, and limitations. Clearly distinguish local tests, fixture-based demonstrations, and
experiments successfully executed on AWS using real data.
Please prioritize a working end-to-end cloud deployment over additional local optimizations or
larger datasets. If time or budget becomes restrictive, first establish that all essential
components work together, then use the remaining resources for performance and scalability
experiments. Continue monitoring AWS expenses and terminate unnecessary resources immediately
after your experiments. Remember that billing information can be delayed, so a displayed balance
of zero does not necessarily indicate zero resource consumption.

Your final evaluation will depend on implementation correctness, completeness, experimental
evidence, and the quality of your analysis. The objective is to demonstrate a functioning
distributed cloud application and your understanding of cloud computing principles, not to
maximize dataset sizes or AWS spending.
