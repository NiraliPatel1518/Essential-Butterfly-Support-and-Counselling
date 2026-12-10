#!/usr/bin/env bash
# =====================================================================
# Move the website to Amazon ECS ONLY (no EC2 server any more).
#
# Run it in the AWS Academy lab's browser terminal (or AWS CloudShell),
# which already has the AWS CLI with the lab's permissions:
#
#     bash scripts/aws/ecs-only-setup.sh prepare    # 1. safe: site not touched
#     bash scripts/aws/ecs-only-setup.sh cutover    # 2. switch (5-10 min downtime)
#     bash scripts/aws/ecs-only-setup.sh cleanup    # 3. later: delete the old ALB
#     bash scripts/aws/ecs-only-setup.sh rollback   # undo step 2 (back to EC2)
#     bash scripts/aws/ecs-only-setup.sh status
#
# Before: browser -> Caddy on EC2 -> ALB -> ECS (1 task); EC2 builds and deploys.
# After:  browser -> Network Load Balancer (same Elastic IP, same address)
#           -> ECS tasks (2, auto scaling to 4), each task = edge (Caddy, HTTPS)
#              -> web (nginx) -> backend; Caddy's certificate on EFS (shared)
#         GitHub -> ECS deployer (Lambda) -> RDS snapshot + ECS rolling deploy
#
# prepare: checks the Docker Hub images, creates the EFS folder for the
#          certificate, the ECS deployer (Lambda + URL + secret), two target
#          groups, a second Elastic IP and the new task definition.
#          The running site is NOT changed.
# cutover: asks for YES, then moves the Elastic IP from EC2 to a new Network
#          Load Balancer, points the ECS service at it (2 tasks), waits until
#          https://<address> answers, turns on auto scaling and STOPS (does
#          not delete) the EC2 instance.
#
# Every step skips what already exists, so it is safe to run again.
# Remembers what it found in ~/eb-ecs-only.env (needed for rollback).
# No secret value is printed, except the new deployer secret ONCE (to put
# into GitHub); it is also stored in SSM.
# =====================================================================
set -Eeuo pipefail

NAME="essential-butterfly"
REGION="${AWS_REGION:-${AWS_DEFAULT_REGION:-us-east-1}}"
export AWS_DEFAULT_REGION="$REGION" AWS_PAGER=""
REPO_SLUG="NiraliPatel1518/essential-butterfly-support-and-counselling"
PUBLIC_IP="${PUBLIC_IP:-184.193.202.252}"
CLUSTER="$NAME"
SERVICE="$NAME"
FAMILY="$NAME"
DEPLOYER="$NAME-deployer"
SECRET_PARAM="/$NAME/deploy_secret"
NLB_NAME="$NAME-nlb"
TG_HTTPS_NAME="$NAME-nlb-https"
TG_HTTP_NAME="$NAME-nlb-http"
EFS_TOKEN="$NAME-caddy-data"
EFS_SG_NAME="$NAME-efs"
EIP2_TAG="$NAME-nlb-second-ip"
MIN_TASKS="${MIN_TASKS:-2}"
MAX_TASKS="${MAX_TASKS:-4}"
STATE_FILE="${STATE_FILE:-$HOME/eb-ecs-only.env}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

log()  { printf '\n==> %s\n' "$*"; }
fail() { printf '\nSTOPPED: %s\n' "$*" >&2; exit 1; }
awst() {   # AWS CLI with plain-text output; "None" becomes ""
    local out
    out="$(aws "$@" --output text)" || return 1
    [[ "$out" == "None" ]] && out=""
    printf '%s' "$out"
}
remember() {   # KEY value -> $STATE_FILE (only the first time)
    touch "$STATE_FILE"; chmod 600 "$STATE_FILE"
    grep -q "^$1=" "$STATE_FILE" || printf '%s="%s"\n' "$1" "$2" >> "$STATE_FILE"
}
load_state() {
    [[ -f "$STATE_FILE" ]] || fail "$STATE_FILE not found. Run: bash scripts/aws/ecs-only-setup.sh prepare"
    # shellcheck disable=SC1090
    source "$STATE_FILE"
}

command -v aws >/dev/null || fail "The AWS CLI is not installed here. Use the lab's terminal or AWS CloudShell."
command -v python3 >/dev/null || fail "python3 is needed."
[[ -f "$ROOT/deploy/ecs/deployer/lambda_function.py" ]] || fail "Run this from the repository folder (deploy/ecs/deployer not found)."

# ---------------------------------------------------------------------
# What is running now (read from AWS, so nothing from the EC2 server is needed)
read_current() {
    ACCOUNT_ID="$(awst sts get-caller-identity --query Account)" \
        || fail "The AWS CLI has no credentials. Start the lab and use its terminal."
    local svc
    svc="$(aws ecs describe-services --cluster "$CLUSTER" --services "$SERVICE" --output json)"
    eval "$(printf '%s' "$svc" | python3 -c '
import json, shlex, sys
s = json.load(sys.stdin)["services"]
if not s or s[0]["status"] != "ACTIVE":
    sys.exit("echo ECS service not found >&2; exit 1")
s = s[0]
net = s["networkConfiguration"]["awsvpcConfiguration"]
lbs = s.get("loadBalancers", [])
print("CUR_TASK_DEF=" + shlex.quote(s["taskDefinition"]))
print("CUR_DESIRED=" + str(s["desiredCount"]))
print("CUR_SUBNETS=" + shlex.quote(",".join(net["subnets"])))
print("CUR_SGS=" + shlex.quote(",".join(net["securityGroups"])))
print("CUR_TG=" + shlex.quote(lbs[0]["targetGroupArn"] if lbs else ""))
print("CUR_LB_CONTAINER=" + shlex.quote(lbs[0]["containerName"] if lbs else ""))
print("CUR_LB_PORT=" + str(lbs[0]["containerPort"] if lbs else 0))
')"
    local td
    td="$(aws ecs describe-task-definition --task-definition "$CUR_TASK_DEF" --output json)"
    eval "$(printf '%s' "$td" | python3 -c '
import json, shlex, sys
td = json.load(sys.stdin)["taskDefinition"]
backend = next(c for c in td["containerDefinitions"] if c["name"] == "backend")
env = {e["name"]: e["value"] for e in backend.get("environment", [])}
out = {
    "DB_URL": env["SPRING_DATASOURCE_URL"],
    "DB_USER": env.get("SPRING_DATASOURCE_USERNAME", "postgres"),
    "SITE_URL": env["APP_PUBLIC_BASE_URL"].rstrip("/"),
    "S3_BUCKET": env["MEMORY_WALL_S3_BUCKET"],
    "S3_REGION": env.get("MEMORY_WALL_S3_REGION", "us-east-1"),
    "SECRET_MAP": ",".join(s["name"] + "=" + s["valueFrom"] for s in backend.get("secrets", [])),
    "LOG_GROUP": backend["logConfiguration"]["options"]["awslogs-group"],
    "CPU_ARCH": td.get("runtimePlatform", {}).get("cpuArchitecture", "X86_64"),
    "LAB_ROLE_ARN": td["executionRoleArn"],
}
for k, v in out.items():
    print(k + "=" + shlex.quote(v))
')"
    [[ -n "${CUR_TASK_DEF:-}" && -n "${SITE_URL:-}" ]] || fail "Could not read the ECS service $SERVICE / its task definition."
    SITE_HOST="${SITE_URL#https://}"
    local db_host="${DB_URL#jdbc:postgresql://}"; db_host="${db_host%%[:/]*}"
    DB_INSTANCE="$(awst rds describe-db-instances \
        --query "DBInstances[?Endpoint.Address=='$db_host'].DBInstanceIdentifier | [0]")"
    [[ -n "$DB_INSTANCE" ]] || fail "RDS instance for $db_host not found."
    IFS=, read -r -a ALL_SUBNETS <<< "$CUR_SUBNETS"
    VPC_ID="$(awst ec2 describe-subnets --subnet-ids "${ALL_SUBNETS[0]}" --query 'Subnets[0].VpcId')"
}

# The two subnets (two Availability Zones) the load balancer and tasks use.
pick_subnets() {
    local sorted
    sorted="$(awst ec2 describe-subnets --subnet-ids "${ALL_SUBNETS[@]}" \
        --query 'sort_by(Subnets,&AvailabilityZone)[].SubnetId')"
    read -r -a SORTED <<< "$(echo "$sorted" | tr '\t' ' ')"
    (( ${#SORTED[@]} >= 2 )) || fail "The service needs at least 2 subnets; found ${#SORTED[@]}."
    SUBNET_A="${SORTED[0]}"; SUBNET_B="${SORTED[1]}"
}

tg_arn() { awst elbv2 describe-target-groups --names "$1" --query 'TargetGroups[0].TargetGroupArn' 2>/dev/null || true; }
nlb_arn() { awst elbv2 describe-load-balancers --names "$NLB_NAME" --query 'LoadBalancers[0].LoadBalancerArn' 2>/dev/null || true; }

# =====================================================================
prepare() {
    log "0. Reading the current setup"
    read_current
    pick_subnets
    echo "Account $ACCOUNT_ID, service $SERVICE ($CUR_TASK_DEF)"
    echo "Address $SITE_URL, database $DB_INSTANCE, subnets $SUBNET_A $SUBNET_B"
    [[ "$SITE_HOST" == "${PUBLIC_IP//./-}.sslip.io" ]] \
        || fail "The site address $SITE_URL does not belong to $PUBLIC_IP. Run again with PUBLIC_IP=<the Elastic IP>."
    remember OLD_TASK_DEF "$CUR_TASK_DEF"
    remember OLD_TG "$CUR_TG"
    remember OLD_LB_CONTAINER "$CUR_LB_CONTAINER"
    remember OLD_LB_PORT "$CUR_LB_PORT"
    remember OLD_SUBNETS "$CUR_SUBNETS"
    remember OLD_DESIRED "$CUR_DESIRED"

    log "1. Images on Docker Hub"
    DOCKERHUB_USER="${DOCKERHUB_USER:-}"
    [[ -n "$DOCKERHUB_USER" ]] || read -r -p "Docker Hub user name (the DOCKER_USERNAME used by CI): " DOCKERHUB_USER
    [[ "$DOCKERHUB_USER" =~ ^[a-z0-9._-]+$ ]] || fail "'$DOCKERHUB_USER' is not a Docker Hub user name."
    SHA="${SHA:-$(curl -fsS "https://api.github.com/repos/$REPO_SLUG/commits/main" \
        | python3 -c 'import json,sys; print(json.load(sys.stdin)["sha"])')}"
    [[ "$SHA" =~ ^[0-9a-f]{40}$ ]] || fail "Could not read the latest commit on main."
    for image in essential-butterfly essential-butterfly-web essential-butterfly-edge; do
        curl -fsS -o /dev/null "https://hub.docker.com/v2/namespaces/$DOCKERHUB_USER/repositories/$image/tags/$SHA" \
            || fail "Docker Hub has no public image $DOCKERHUB_USER/$image:$SHA. Wait until CI's 'Publish Docker Images' job of that commit is green, and make sure the repositories are public."
        echo "  $DOCKERHUB_USER/$image:$SHA"
    done
    remember DOCKERHUB_USER "$DOCKERHUB_USER"

    log "2. Security group rules"
    TASK_SG="${CUR_SGS%%,*}"
    for port in 80 443; do
        aws ec2 authorize-security-group-ingress --group-id "$TASK_SG" --ip-permissions \
            "IpProtocol=tcp,FromPort=$port,ToPort=$port,IpRanges=[{CidrIp=0.0.0.0/0,Description=Visitors-via-NLB}]" \
            >/dev/null 2>&1 || true
    done
    EFS_SG="$(awst ec2 describe-security-groups --filters Name=vpc-id,Values="$VPC_ID" Name=group-name,Values="$EFS_SG_NAME" \
        --query 'SecurityGroups[0].GroupId')"
    [[ -n "$EFS_SG" ]] || EFS_SG="$(awst ec2 create-security-group --vpc-id "$VPC_ID" --group-name "$EFS_SG_NAME" \
        --description "EFS for Caddy certificates: NFS from the ECS tasks only" --query GroupId)"
    aws ec2 authorize-security-group-ingress --group-id "$EFS_SG" --ip-permissions \
        "IpProtocol=tcp,FromPort=2049,ToPort=2049,UserIdGroupPairs=[{GroupId=$TASK_SG,Description=ECS-tasks}]" \
        >/dev/null 2>&1 || true
    echo "Tasks $TASK_SG accept 80/443; EFS $EFS_SG accepts NFS from the tasks"

    log "3. EFS folder for the HTTPS certificate (shared by all tasks)"
    EFS_ID="$(awst efs describe-file-systems --creation-token "$EFS_TOKEN" --query 'FileSystems[0].FileSystemId')"
    if [[ -z "$EFS_ID" ]]; then
        EFS_ID="$(awst efs create-file-system --creation-token "$EFS_TOKEN" --encrypted \
            --performance-mode generalPurpose --throughput-mode bursting \
            --tags Key=Name,Value="$EFS_TOKEN" --query FileSystemId)"
    fi
    for i in $(seq 1 30); do
        [[ "$(awst efs describe-file-systems --file-system-id "$EFS_ID" --query 'FileSystems[0].LifeCycleState')" == available ]] && break
        sleep 5
    done
    for subnet in "$SUBNET_A" "$SUBNET_B"; do
        existing="$(awst efs describe-mount-targets --file-system-id "$EFS_ID" \
            --query "MountTargets[?SubnetId=='$subnet'].MountTargetId | [0]")"
        [[ -n "$existing" ]] || aws efs create-mount-target --file-system-id "$EFS_ID" \
            --subnet-id "$subnet" --security-groups "$EFS_SG" >/dev/null
    done
    echo "EFS $EFS_ID (mount targets in both subnets)"

    log "4. Second Elastic IP (the load balancer needs one per Availability Zone)"
    EIP1_ALLOC="$(awst ec2 describe-addresses --public-ips "$PUBLIC_IP" --query 'Addresses[0].AllocationId')" \
        || fail "Elastic IP $PUBLIC_IP not found in this account."
    EIP2_ALLOC="$(awst ec2 describe-addresses --filters Name=tag:Name,Values="$EIP2_TAG" --query 'Addresses[0].AllocationId')"
    [[ -n "$EIP2_ALLOC" ]] || EIP2_ALLOC="$(awst ec2 allocate-address --domain vpc \
        --tag-specifications "ResourceType=elastic-ip,Tags=[{Key=Name,Value=$EIP2_TAG}]" --query AllocationId)"
    echo "Main $PUBLIC_IP ($EIP1_ALLOC), second $EIP2_ALLOC"

    log "5. Target groups for the Network Load Balancer"
    for pair in "$TG_HTTPS_NAME:443" "$TG_HTTP_NAME:80"; do
        name="${pair%%:*}"; port="${pair##*:}"
        arn="$(tg_arn "$name")"
        if [[ -z "$arn" ]]; then
            # Health check: HTTP on port 80 /lb-health -> Caddy -> nginx -> backend
            # /api/features, so a task is only "healthy" when the whole chain works.
            arn="$(awst elbv2 create-target-group --name "$name" --protocol TCP --port "$port" \
                --vpc-id "$VPC_ID" --target-type ip \
                --health-check-protocol HTTP --health-check-port 80 --health-check-path /lb-health \
                --matcher HttpCode=200 --health-check-interval-seconds 30 \
                --healthy-threshold-count 2 --unhealthy-threshold-count 3 \
                --query 'TargetGroups[0].TargetGroupArn')"
        fi
        aws elbv2 modify-target-group-attributes --target-group-arn "$arn" --attributes \
            Key=deregistration_delay.timeout_seconds,Value=30 Key=preserve_client_ip.enabled,Value=true >/dev/null
        echo "  $name -> $arn"
    done

    log "6. ECS deployer (Lambda) and its secret"
    NEW_SECRET=""
    if ! aws ssm get-parameter --name "$SECRET_PARAM" >/dev/null 2>&1; then
        NEW_SECRET="$(python3 -c 'import secrets; print(secrets.token_hex(32))')"
        aws ssm put-parameter --name "$SECRET_PARAM" --type SecureString --value "$NEW_SECRET" >/dev/null
    fi
    zip_file="$(mktemp -d)/deployer.zip"
    (cd "$ROOT/deploy/ecs/deployer" && python3 -m zipfile -c "$zip_file" lambda_function.py)
    env_vars="Variables={CLUSTER=$CLUSTER,SERVICE=$SERVICE,DB_INSTANCE=$DB_INSTANCE,SECRET_PARAM=$SECRET_PARAM,MIN_TASKS=$MIN_TASKS,MAX_TASKS=$MAX_TASKS}"
    if aws lambda get-function --function-name "$DEPLOYER" >/dev/null 2>&1; then
        aws lambda update-function-code --function-name "$DEPLOYER" --zip-file "fileb://$zip_file" >/dev/null
        aws lambda wait function-updated-v2 --function-name "$DEPLOYER"
        aws lambda update-function-configuration --function-name "$DEPLOYER" --timeout 900 \
            --memory-size 256 --environment "$env_vars" >/dev/null
    else
        aws lambda create-function --function-name "$DEPLOYER" --runtime python3.12 \
            --handler lambda_function.lambda_handler --role "$LAB_ROLE_ARN" \
            --zip-file "fileb://$zip_file" --timeout 900 --memory-size 256 \
            --environment "$env_vars" >/dev/null
    fi
    aws lambda wait function-active-v2 --function-name "$DEPLOYER"
    aws lambda wait function-updated-v2 --function-name "$DEPLOYER"
    DEPLOY_URL="$(awst lambda get-function-url-config --function-name "$DEPLOYER" --query FunctionUrl 2>/dev/null || true)"
    if [[ -z "$DEPLOY_URL" ]]; then
        DEPLOY_URL="$(awst lambda create-function-url-config --function-name "$DEPLOYER" \
            --auth-type NONE --query FunctionUrl)"
    fi
    # Anyone may CALL the URL; the function itself refuses every request
    # that is not signed with the secret.
    aws lambda add-permission --function-name "$DEPLOYER" --statement-id url-public \
        --action lambda:InvokeFunctionUrl --principal '*' --function-url-auth-type NONE >/dev/null 2>&1 || true
    aws lambda add-permission --function-name "$DEPLOYER" --statement-id url-invoke \
        --action lambda:InvokeFunction --principal '*' --invoked-via-function-url >/dev/null 2>&1 || true
    remember DEPLOY_URL "$DEPLOY_URL"
    echo "Deployer URL: $DEPLOY_URL"
    echo "Testing the deployer..."
    sleep 5
    answer="$(DEPLOY_URL="$DEPLOY_URL" DEPLOY_SECRET="$(awst ssm get-parameter --name "$SECRET_PARAM" \
        --with-decryption --query Parameter.Value)" python3 "$ROOT/scripts/deploy/ecs-call.py" status "")" \
        || fail "The deployer did not answer correctly: $answer"
    echo "Deployer answers: OK"

    log "7. New task definition (3 containers, health checks, EFS); not started yet"
    NEW_TASK_DEF="$(FAMILY="$FAMILY" CPU_ARCH="$CPU_ARCH" LAB_ROLE_ARN="$LAB_ROLE_ARN" EFS_ID="$EFS_ID" \
        BACKEND_IMAGE="$DOCKERHUB_USER/essential-butterfly:$SHA" \
        WEB_IMAGE="$DOCKERHUB_USER/essential-butterfly-web:$SHA" \
        EDGE_IMAGE="$DOCKERHUB_USER/essential-butterfly-edge:$SHA" \
        DB_URL="$DB_URL" DB_USER="$DB_USER" SITE_URL="$SITE_URL" SITE_HOST="$SITE_HOST" \
        S3_BUCKET="$S3_BUCKET" S3_REGION="$S3_REGION" LOG_GROUP="$LOG_GROUP" AWS_REGION="$REGION" \
        SECRET_MAP="$SECRET_MAP" python3 "$ROOT/deploy/ecs/render-task-definition.py" > /tmp/eb-taskdef.json \
        && awst ecs register-task-definition --cli-input-json file:///tmp/eb-taskdef.json \
           --query 'taskDefinition.taskDefinitionArn')" || fail "Registering the new task definition failed."
    rm -f /tmp/eb-taskdef.json
    for key in EFS_ID EIP1_ALLOC EIP2_ALLOC SUBNET_A SUBNET_B NEW_TASK_DEF DB_INSTANCE; do
        sed -i "/^$key=/d" "$STATE_FILE"; remember "$key" "${!key}"
    done
    echo "$NEW_TASK_DEF"

    cat <<EOF

=====================================================================
PREPARE DONE. The live site was not changed.

Put these into GitHub (Settings -> Secrets and variables -> Actions):
  Variable  DEPLOY_URL     = $DEPLOY_URL
EOF
    if [[ -n "$NEW_SECRET" ]]; then
        cat <<EOF
  Secret    DEPLOY_SECRET  = $NEW_SECRET
            (shown only this once; it is also stored in SSM $SECRET_PARAM.
             After copying it, run: clear)
EOF
    else
        echo "  Secret    DEPLOY_SECRET  = (already created earlier; to see it: aws ssm get-parameter --name $SECRET_PARAM --with-decryption --query Parameter.Value --output text)"
    fi
    cat <<EOF

Next:  bash scripts/aws/ecs-only-setup.sh cutover
=====================================================================
EOF
}

# =====================================================================
wait_rollout() {   # task-def-arn -> 0 when COMPLETED
    local primary td state
    for i in $(seq 1 60); do
        primary="$(awst ecs describe-services --cluster "$CLUSTER" --services "$SERVICE" \
            --query "services[0].deployments[?status=='PRIMARY'] | [0].[taskDefinition,rolloutState]")" || primary=""
        td="$(printf '%s' "$primary" | cut -f1)"; state="$(printf '%s' "$primary" | cut -f2)"
        echo "  $(date -u +%H:%M:%S) rollout: ${state:-starting}"
        [[ "$td" == "$1" && "$state" == COMPLETED ]] && return 0
        [[ "$state" == FAILED || ( -n "$td" && "$td" != "$1" ) ]] && return 1
        sleep 20
    done
    return 1
}

cutover() {
    load_state
    read_current
    [[ -n "${NEW_TASK_DEF:-}" ]] || fail "Run prepare first."
    TG_HTTPS="$(tg_arn "$TG_HTTPS_NAME")"; TG_HTTP="$(tg_arn "$TG_HTTP_NAME")"
    [[ -n "$TG_HTTPS" && -n "$TG_HTTP" ]] || fail "Target groups missing; run prepare again."

    log "Who has the Elastic IP $PUBLIC_IP now?"
    assoc="$(awst ec2 describe-addresses --allocation-ids "$EIP1_ALLOC" \
        --query 'Addresses[0].[AssociationId,InstanceId,NetworkInterfaceOwnerId]')"
    ASSOC_ID="$(printf '%s' "$assoc" | cut -f1)"; EC2_INSTANCE="$(printf '%s' "$assoc" | cut -f2)"
    [[ "$ASSOC_ID" == "None" ]] && ASSOC_ID=""; [[ "$EC2_INSTANCE" == "None" ]] && EC2_INSTANCE=""
    [[ -n "$EC2_INSTANCE" ]] && remember EC2_INSTANCE "$EC2_INSTANCE"
    echo "EC2 instance: ${EC2_INSTANCE:-none (already moved)}"

    cat <<EOF

This will:
  1. take $PUBLIC_IP away from the EC2 server  (the site goes DOWN now)
  2. give it to a new Network Load Balancer
  3. start 2 ECS tasks of the new version behind it (about 5-10 minutes)
  4. check https://$SITE_HOST, turn on auto scaling ($MIN_TASKS-$MAX_TASKS tasks)
  5. STOP (not delete) the EC2 server
Undo at any time with:  bash scripts/aws/ecs-only-setup.sh rollback
EOF
    read -r -p "Type YES to continue: " answer
    [[ "$answer" == YES ]] || fail "Cancelled; nothing was changed."

    if [[ -n "$ASSOC_ID" && -z "$(nlb_arn)" ]]; then
        log "1. Taking the Elastic IP from EC2"
        aws ec2 disassociate-address --association-id "$ASSOC_ID"
    fi

    log "2. Network Load Balancer"
    NLB="$(nlb_arn)"
    if [[ -z "$NLB" ]]; then
        NLB="$(awst elbv2 create-load-balancer --name "$NLB_NAME" --type network --scheme internet-facing \
            --subnet-mappings "SubnetId=$SUBNET_A,AllocationId=$EIP1_ALLOC" "SubnetId=$SUBNET_B,AllocationId=$EIP2_ALLOC" \
            --query 'LoadBalancers[0].LoadBalancerArn')" || fail "Could not create the load balancer. Undo: bash scripts/aws/ecs-only-setup.sh rollback"
    fi
    aws elbv2 wait load-balancer-available --load-balancer-arns "$NLB"
    aws elbv2 modify-load-balancer-attributes --load-balancer-arn "$NLB" \
        --attributes Key=load_balancing.cross_zone.enabled,Value=true >/dev/null
    for pair in "443:$TG_HTTPS" "80:$TG_HTTP"; do
        port="${pair%%:*}"; tg="${pair#*:}"
        have="$(awst elbv2 describe-listeners --load-balancer-arn "$NLB" --query "Listeners[?Port==\`$port\`].ListenerArn | [0]")"
        [[ -n "$have" ]] || aws elbv2 create-listener --load-balancer-arn "$NLB" --protocol TCP --port "$port" \
            --default-actions Type=forward,TargetGroupArn="$tg" >/dev/null
    done
    echo "Load balancer ready on $PUBLIC_IP (ports 80, 443)"

    log "3. ECS service -> new version, 2 tasks, behind the new load balancer"
    aws ecs update-service --cluster "$CLUSTER" --service "$SERVICE" \
        --task-definition "$NEW_TASK_DEF" --desired-count "$MIN_TASKS" \
        --network-configuration "awsvpcConfiguration={subnets=[$SUBNET_A,$SUBNET_B],securityGroups=[$CUR_SGS],assignPublicIp=ENABLED}" \
        --load-balancers "targetGroupArn=$TG_HTTPS,containerName=edge,containerPort=443" \
                         "targetGroupArn=$TG_HTTP,containerName=edge,containerPort=80" \
        --health-check-grace-period-seconds 300 \
        --deployment-configuration "deploymentCircuitBreaker={enable=true,rollback=true},maximumPercent=200,minimumHealthyPercent=100" \
        >/dev/null || fail "Updating the ECS service failed. Undo: bash scripts/aws/ecs-only-setup.sh rollback"
    echo "Waiting for ECS (new tasks healthy behind the load balancer; usually 5-10 minutes)..."
    if ! wait_rollout "$NEW_TASK_DEF"; then
        aws ecs describe-services --cluster "$CLUSTER" --services "$SERVICE" \
            --query 'services[0].events[0:8].[createdAt,message]' --output text >&2 || true
        fail "The new tasks did not become healthy (events above; logs: CloudWatch $LOG_GROUP). Undo: bash scripts/aws/ecs-only-setup.sh rollback"
    fi

    log "4. Checking https://$SITE_HOST"
    ok=""
    for i in $(seq 1 24); do
        if curl -fsS --max-time 15 -o /dev/null "https://$SITE_HOST/api/features"; then ok=yes; break; fi
        sleep 10
    done
    [[ -n "$ok" ]] || fail "https://$SITE_HOST does not answer (certificate not issued yet?). Check CloudWatch $LOG_GROUP (edge). Undo: bash scripts/aws/ecs-only-setup.sh rollback"
    echo "The site answers over HTTPS through ECS."

    log "5. Auto scaling ($MIN_TASKS-$MAX_TASKS tasks, target 60% CPU)"
    aws iam create-service-linked-role --aws-service-name ecs.application-autoscaling.amazonaws.com >/dev/null 2>&1 || true
    if aws application-autoscaling register-scalable-target --service-namespace ecs \
            --resource-id "service/$CLUSTER/$SERVICE" --scalable-dimension ecs:service:DesiredCount \
            --min-capacity "$MIN_TASKS" --max-capacity "$MAX_TASKS" >/dev/null 2>&1 \
       && aws application-autoscaling put-scaling-policy --service-namespace ecs \
            --resource-id "service/$CLUSTER/$SERVICE" --scalable-dimension ecs:service:DesiredCount \
            --policy-name "$NAME-cpu-60" --policy-type TargetTrackingScaling \
            --target-tracking-scaling-policy-configuration \
            '{"TargetValue":60.0,"PredefinedMetricSpecification":{"PredefinedMetricType":"ECSServiceAverageCPUUtilization"},"ScaleOutCooldown":60,"ScaleInCooldown":300}' \
            >/dev/null 2>&1; then
        echo "Auto scaling on."
    else
        echo "WARNING: the lab did not allow auto scaling; the service keeps $MIN_TASKS tasks (ECS still replaces failed ones)."
    fi

    if [[ -n "${EC2_INSTANCE:-}" ]]; then
        log "6. Stopping (not deleting) the EC2 server $EC2_INSTANCE"
        aws ec2 stop-instances --instance-ids "$EC2_INSTANCE" >/dev/null || echo "WARNING: could not stop it; stop it in the EC2 console."
    fi

    cat <<EOF

=====================================================================
DONE. https://$SITE_HOST is served by ECS only:
  NLB ($PUBLIC_IP) -> $MIN_TASKS ECS tasks [edge (Caddy) -> web (nginx) -> backend]
The EC2 server is stopped; nothing runs on it.

In GitHub (Settings -> Secrets and variables -> Actions), DELETE the old:
  secrets EC2_HOST, EC2_SSH_KEY, EC2_HOST_KEY and variable DEPLOY_TARGET
Keep AUTO_DEPLOY=true and SITE_URL. Deploys now go through DEPLOY_URL.

After a few good days:  bash scripts/aws/ecs-only-setup.sh cleanup
=====================================================================
EOF
}

# =====================================================================
rollback() {
    load_state
    read_current
    [[ -n "${OLD_TG:-}" && -n "${OLD_TASK_DEF:-}" ]] || fail "Nothing to roll back to."
    read -r -p "Back to the EC2 setup (Caddy on EC2 -> ALB -> ECS). Type YES: " answer
    [[ "$answer" == YES ]] || fail "Cancelled."
    aws application-autoscaling deregister-scalable-target --service-namespace ecs \
        --resource-id "service/$CLUSTER/$SERVICE" --scalable-dimension ecs:service:DesiredCount >/dev/null 2>&1 || true
    log "1. ECS service back to the old version behind the old load balancer"
    aws ecs update-service --cluster "$CLUSTER" --service "$SERVICE" \
        --task-definition "$OLD_TASK_DEF" --desired-count "${OLD_DESIRED:-1}" \
        --network-configuration "awsvpcConfiguration={subnets=[$OLD_SUBNETS],securityGroups=[$CUR_SGS],assignPublicIp=ENABLED}" \
        --load-balancers "targetGroupArn=$OLD_TG,containerName=$OLD_LB_CONTAINER,containerPort=$OLD_LB_PORT" >/dev/null
    log "2. Deleting the Network Load Balancer (frees the Elastic IP)"
    NLB="$(nlb_arn)"
    if [[ -n "$NLB" ]]; then
        aws elbv2 delete-load-balancer --load-balancer-arn "$NLB"
        aws elbv2 wait load-balancers-deleted --load-balancer-arns "$NLB"
        sleep 20
    fi
    if [[ -n "${EC2_INSTANCE:-}" ]]; then
        log "3. Starting EC2 and giving it the Elastic IP back"
        aws ec2 start-instances --instance-ids "$EC2_INSTANCE" >/dev/null
        aws ec2 wait instance-running --instance-ids "$EC2_INSTANCE"
        aws ec2 associate-address --allocation-id "$EIP1_ALLOC" --instance-id "$EC2_INSTANCE" >/dev/null
    fi
    echo
    echo "Rolled back. Wait for ECS (ECS console > Events), then open $SITE_URL."
    echo "On the EC2 server, Caddy starts with Docker; if not: cd ~/app && sudo docker compose -f docker-compose.yml -f docker-compose.aws.yml up -d caddy"
}

cleanup() {
    load_state
    read_current
    [[ "$CUR_LB_CONTAINER" == edge ]] || fail "The service still uses the old load balancer; run cutover first."
    old_alb="$(awst elbv2 describe-load-balancers --names "$NAME-alb" --query 'LoadBalancers[0].LoadBalancerArn' 2>/dev/null || true)"
    read -r -p "Delete the old Application Load Balancer and its target group (saves credit). Type YES: " answer
    [[ "$answer" == YES ]] || fail "Cancelled."
    if [[ -n "$old_alb" ]]; then
        aws elbv2 delete-load-balancer --load-balancer-arn "$old_alb"
        aws elbv2 wait load-balancers-deleted --load-balancer-arns "$old_alb"
    fi
    [[ -n "${OLD_TG:-}" ]] && aws elbv2 delete-target-group --target-group-arn "$OLD_TG" >/dev/null 2>&1 || true
    echo "Old load balancer removed. (Rollback to EC2 is no longer possible.)"
    echo "The stopped EC2 instance can be terminated in the EC2 console once you no longer need its old files."
}

status() {
    read_current
    echo "Service $SERVICE: $CUR_TASK_DEF, desired $CUR_DESIRED, behind ${CUR_LB_CONTAINER:-?}:${CUR_LB_PORT}"
    awst ecs describe-services --cluster "$CLUSTER" --services "$SERVICE" \
        --query 'services[0].[desiredCount,runningCount]' | awk '{print "Tasks wanted " $1 ", running " $2}'
    echo "Address: $SITE_URL"
}

case "${1:-}" in
    prepare)  prepare ;;
    cutover)  cutover ;;
    rollback) rollback ;;
    cleanup)  cleanup ;;
    status)   status ;;
    *) fail "usage: ecs-only-setup.sh prepare|cutover|cleanup|rollback|status" ;;
esac
