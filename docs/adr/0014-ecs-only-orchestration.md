# ADR-0014: Amazon ECS only: ECS orchestrates the containers, no EC2 server

Status: Accepted
Date: 2026-12-10

## Context
Professor's feedback on the deployment:
- *Review the deployment architecture to ensure ECS is being used appropriately for container orchestration rather than just load balancing.*
- *The distinction between EC2 deployment and ECS orchestration ... needs to be updated.*
- In the presentation: use ECS only, stop using the EC2 instance, and do not keep two separate deploy scripts.

Before this decision the EC2 server still did most of the work: Caddy on EC2 gave the HTTPS address and forwarded to an Application Load Balancer; GitHub logged in to EC2 over SSH, EC2 built the images, pushed them to ECR and updated ECS; database backups were files on the EC2 disk; and a second deploy script (`ec2-deploy.sh`) plus `switch-site.sh` could still run the whole site on EC2 with Docker Compose. ECS ran only **one** task, so it looked like "one container behind a load balancer".

## EC2 deployment vs ECS orchestration
| | EC2 deployment (before) | ECS orchestration (now) |
|---|---|---|
| Who runs the containers | We do: Docker Compose on a server we start, patch and log in to | ECS: we describe the task (containers, CPU, memory, health checks) and the number of copies; ECS places and runs them on Fargate |
| A container crashes | Stays down until someone notices | ECS sees the failed health check and starts a replacement |
| More visitors | Nothing happens | Auto scaling adds tasks (2 -> up to 4 at 60 % CPU) and removes them later |
| New release | Script stops and starts containers on the server | ECS rolling deployment: new tasks start, must pass health checks, then old tasks stop; a broken release is rolled back by the circuit breaker |
| Container start order | `depends_on` in Compose | `dependsOn` with `HEALTHY`: web waits for a healthy backend, edge for a healthy web |
| Server to maintain | Yes (EC2 must be started by hand every lab session) | None (Fargate) |

## Decision
- **Only ECS.** The service runs **2 Fargate tasks** in two Availability Zones (auto scaling 2-4). Each task has three containers that share one network: `edge` (Caddy, HTTPS) -> `web` (nginx: React build, security headers, rate limits, `/api/` proxy) -> `backend` (Spring Boot). Every container has a health check; the start order uses `dependsOn: HEALTHY`. Task definition: `deploy/ecs/task-definition.template.json`.
- **HTTPS without EC2.** A Network Load Balancer keeps the same Elastic IP, so the address `https://184-193-202-252.sslip.io` does not change. It passes TCP 80/443 to the tasks; Caddy in each task gets the Let's Encrypt certificate. The certificate is kept on a small EFS folder shared by all tasks, so a new task reuses it. (ACM needs a domain we own and CloudFront is not allowed in the lab, so the load balancer cannot do HTTPS itself.)
- **One deploy path, no server.** CI builds and publishes the three images to Docker Hub (tag = commit id). `deploy.yml` sends one signed request to the **ECS deployer**, a small AWS Lambda function that runs with the lab's LabRole: RDS snapshot (newest 7 kept), new task definition with the new image tags, ECS service update. GitHub needs no AWS keys (Learner Lab keys expire every session) and nothing logs in to a server. `deploy.yml` waits for ECS and runs the post-deployment smoke test.
- Removed: `ec2-deploy.sh`, `ecs-deploy.sh`, `switch-site.sh`, `ecs-setup.sh`, `ecs-scale.sh`, `lib-aws.sh` and the one-time copy scripts. One-time setup: `scripts/aws/ecs-only-setup.sh`. Turning the site off/on: the **Site on/off** workflow.
- **No database change.** No migration, no table or column change; the data stays in RDS, photos in S3, secrets in SSM.

## Options considered
- Keep Caddy on EC2 in front of ECS: works, but EC2 stays and must be started by hand, which is what the feedback asked us to remove.
- ALB with an ACM certificate: the clean AWS way, but needs a domain name we control.
- GitHub Actions calling AWS directly: needs AWS keys in GitHub, and Learner Lab keys expire every session.
- CodeBuild/CodePipeline: not reliably available in the Learner Lab.

## Consequences
Good:
- No server to start, patch or log in to; the lab only has to be running.
- ECS visibly orchestrates: copies, self-healing, scaling, rolling releases with rollback.
- The site survives the loss of one task or one Availability Zone.
- Every deploy is preceded by an RDS snapshot.

Risks and limits:
- Two tasks cost about twice as much Fargate time as one (the Site on/off workflow turns them off).
- The deployer URL is public; every request must be signed with the secret (HMAC) and be less than 5 minutes old, otherwise it is refused.
- Docker Hub images must be public (ECS pulls them without a login).
- If the lab does not stop Fargate tasks when a session ends, the site keeps running (and costing) until it is turned off.
