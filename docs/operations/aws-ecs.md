# Running the site on Amazon ECS (ECS only, no EC2)

Why and how it was decided: [ADR-0014](../adr/0014-ecs-only-orchestration.md).

```
Browser
  -> https://184-193-202-252.sslip.io
  -> Network Load Balancer (Elastic IP 184.193.202.252, TCP 80/443, 2 AZs)
  -> ECS service "essential-butterfly" (Fargate, 2 tasks, auto scaling 2-4)
       each task:  edge (Caddy, HTTPS)  ->  web (nginx, :8081)  ->  backend (Spring Boot, :8080)
                   certificate on EFS (shared by all tasks)
  -> Amazon RDS (PostgreSQL), Amazon S3 (photos), SSM Parameter Store (secrets)

GitHub: CI tests -> publishes images to Docker Hub (tag = commit id)
        -> deploy.yml -> ECS deployer (Lambda, signed request)
        -> RDS snapshot -> new task definition -> ECS rolling deployment
        -> deploy.yml waits for ECS -> smoke test of the live site
```

What ECS does by itself:
- keeps **2 tasks** running in two Availability Zones and replaces one whose health check fails;
- starts `web` only when `backend` is healthy, and `edge` only when `web` is healthy;
- adds tasks (up to 4) when the average CPU is above 60 %, removes them later;
- deploys a new version task by task and rolls back by itself if it never becomes healthy.

## A. One-time switch from EC2 to ECS only

Needs: the change merged to `main` and the CI run of that merge green
(its **Publish Docker Images** job publishes `essential-butterfly`,
`essential-butterfly-web` and `essential-butterfly-edge` to Docker Hub).
The three Docker Hub repositories must be **public**.

1. Start the lab. Open the lab's **terminal** (or AWS CloudShell) and get the code:
   ```
   curl -fsSL https://github.com/NiraliPatel1518/essential-butterfly-support-and-counselling/archive/refs/heads/main.tar.gz | tar xz
   cd essential-butterfly-support-and-counselling-main
   ```
2. Prepare (the live site is not changed):
   ```
   bash scripts/aws/ecs-only-setup.sh prepare
   ```
   It asks for the Docker Hub user name, creates the EFS folder, the ECS
   deployer, the target groups, a second Elastic IP and the new task
   definition, and prints **DEPLOY_URL** and **DEPLOY_SECRET**.
3. In GitHub -> Settings -> Secrets and variables -> Actions: add the
   variable `DEPLOY_URL` and the secret `DEPLOY_SECRET`.
4. Switch (about 5-10 minutes without the site):
   ```
   bash scripts/aws/ecs-only-setup.sh cutover
   ```
   Type `YES`. It moves the Elastic IP from EC2 to the new load balancer,
   starts 2 tasks, waits until `https://184-193-202-252.sslip.io` answers,
   turns on auto scaling and **stops** the EC2 server (not deleted).
5. In GitHub delete the old secrets `EC2_HOST`, `EC2_SSH_KEY`,
   `EC2_HOST_KEY` and the variable `DEPLOY_TARGET`. Keep `AUTO_DEPLOY` and `SITE_URL`.
6. After a few good days: `bash scripts/aws/ecs-only-setup.sh cleanup`
   (deletes the old Application Load Balancer), then terminate the stopped
   EC2 instance in the console.

**Undo step 4:** `bash scripts/aws/ecs-only-setup.sh rollback` (old ECS
version behind the old load balancer, EC2 started and given the Elastic IP
back). Only possible before `cleanup`.

## B. Every lab session

Nothing to do. Start the lab; ECS keeps the service at 2 tasks.

## C. Deploying

Merge to `main` -> CI green -> **Deploy to ECS** runs by itself (variable
`AUTO_DEPLOY=true`). Its log shows the RDS snapshot, the new task
definition, the rollout (`COMPLETED`) and the smoke test.
Older version: Actions -> Deploy to ECS -> Run workflow -> commit id on `main`.
If the lab was off, the deploy fails with "deployer not reachable": start
the lab and use **Re-run jobs**.

## D. Turning the site off / on (saves credit)

Actions -> **Site on/off** -> Run workflow -> `off` (0 tasks) or `on`
(2 tasks, auto scaling 2-4, ready in about 4-6 minutes). RDS, S3 and every
setting stay as they are. The load balancer and EFS still cost a little.

## E. Database backups

Before every deploy the deployer takes an RDS snapshot named
`eb-predeploy-<date>-<commit>` (RDS -> Snapshots); the newest 7 are kept.
RDS also keeps its own automatic daily backups. Restore = RDS -> Snapshots
-> Restore snapshot (creates a NEW database; check it before switching).

## F. Troubleshooting

| Problem | Where to look |
|---|---|
| Site shows nothing / 502 | ECS -> Clusters -> essential-butterfly -> Services -> Events; Tasks (stopped reason). Is the site off? Run **Site on/off** -> `on`. Is RDS stopped? RDS -> Databases -> Start. |
| A task keeps restarting | CloudWatch -> Log groups -> `/ecs/essential-butterfly` (streams `backend/…`, `web/…`, `edge/…`) |
| HTTPS certificate error | Log stream `edge/…` (Let's Encrypt messages). Port 80 and 443 must reach the tasks (security group of the tasks). |
| Deploy says "bad signature" | `DEPLOY_SECRET` in GitHub differs from SSM `/essential-butterfly/deploy_secret` |
| Deploy says "ROLLED_BACK" | The new version failed its health checks; ECS kept the old one. Read the backend logs. |
| Deploy cannot pull the image | The Docker Hub repository is private or the image of that commit was not published |
