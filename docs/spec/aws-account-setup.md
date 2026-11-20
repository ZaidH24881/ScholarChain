# AWS account setup (2026-11-19)

- Account type: AWS new sign-up experience, Paid plan, single project.
- Advanced features: NOT activated (activation is irreversible and removes the spend limit).
- Spend limit: $24/month (project pauses at the limit; notifications at 50/75/90%). Early cost controls skipped.
- Home region: us-east-2 (Ohio). Regional services outside the home region are denied by AWS's service control policy. All infrastructure, Terraform, and application config must use us-east-2.
- CLI access: `aws login --profile scholarchain` (temporary project credentials as AccountFullAccessRole; re-run aws login when the session expires). No IAM users or long-term access keys.
- Verified 2026-11-19 in us-east-2 with list calls: STS, DynamoDB, S3 Vectors, EMR, Neptune all allowed.
- Tools that do not read login credentials directly (Terraform, the Scala app) get them via:
  `eval "$(aws configure export-credentials --profile scholarchain --format env)"`
- Do not enable the AWS CLI's "AWS skills / AWS MCP server" integration for coding agents.
