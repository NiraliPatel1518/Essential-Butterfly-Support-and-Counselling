"""ECS deployer: the AWS Lambda function that replaces the EC2 build server.

GitHub Actions (.github/workflows/deploy.yml and site-power.yml) calls this
function's URL with a signed request. The function runs inside AWS with the
lab's LabRole, so GitHub never needs AWS keys (Learner Lab keys expire every
session) and there is no server to SSH into.

Actions (JSON body, signed with HMAC-SHA256 in the X-Signature header):
  {"action": "deploy", "sha": "<40-hex commit>", "ts": <unix seconds>}
      1. RDS snapshot BEFORE the new backend starts (Flyway migrates on
         start); waits until the snapshot is complete. Keeps the newest 7.
      2. Copies the service's current task definition, points the backend,
         web and edge images at the new commit tag (published to Docker Hub
         by the CI job "Publish Docker Images") and registers it.
      3. Updates the ECS service. ECS then does a rolling deployment: it
         starts new tasks, waits for their health checks and the load
         balancer, then stops the old ones. If the new tasks never become
         healthy, the deployment circuit breaker rolls back by itself.
  {"action": "status", "taskDefinition": "<arn>", "ts": ...}
      Rollout state of the service (used by deploy.yml to wait).
  {"action": "power", "state": "on" | "off", "ts": ...}
      on  = auto scaling 2-4 tasks (2 running);  off = 0 tasks.

Settings come from environment variables written by
scripts/aws/ecs-only-setup.sh; the shared secret is read from SSM.
"""
import hashlib
import hmac
import json
import os
import re
import time
from datetime import datetime, timezone

import boto3

CLUSTER = os.environ["CLUSTER"]
SERVICE = os.environ["SERVICE"]
DB_INSTANCE = os.environ["DB_INSTANCE"]
SECRET_PARAM = os.environ["SECRET_PARAM"]
MIN_TASKS = int(os.environ.get("MIN_TASKS", "2"))
MAX_TASKS = int(os.environ.get("MAX_TASKS", "4"))
KEEP_SNAPSHOTS = int(os.environ.get("KEEP_SNAPSHOTS", "7"))
SNAPSHOT_PREFIX = "eb-predeploy-"
DEPLOYED_CONTAINERS = ("backend", "web", "edge")
MAX_CLOCK_SKEW = 300  # seconds

ecs = boto3.client("ecs")
rds = boto3.client("rds")
ssm = boto3.client("ssm")
scaling = boto3.client("application-autoscaling")

_secret_cache = None


class Refused(Exception):
    def __init__(self, status, message):
        super().__init__(message)
        self.status = status


def _secret():
    global _secret_cache
    if _secret_cache is None:
        _secret_cache = ssm.get_parameter(Name=SECRET_PARAM, WithDecryption=True)[
            "Parameter"]["Value"].encode()
    return _secret_cache


def _reply(status, body):
    return {
        "statusCode": status,
        "headers": {"Content-Type": "application/json"},
        "body": json.dumps(body, default=str),
    }


def _read_request(event):
    body = event.get("body") or ""
    if event.get("isBase64Encoded"):
        import base64
        body = base64.b64decode(body).decode()
    headers = {k.lower(): v for k, v in (event.get("headers") or {}).items()}
    given = headers.get("x-signature", "")
    expected = hmac.new(_secret(), body.encode(), hashlib.sha256).hexdigest()
    if not hmac.compare_digest(given, expected):
        raise Refused(403, "bad signature")
    try:
        request = json.loads(body)
    except ValueError:
        raise Refused(400, "body is not JSON")
    if abs(time.time() - float(request.get("ts", 0))) > MAX_CLOCK_SKEW:
        raise Refused(403, "request too old (check the clock / re-run)")
    return request


# ---------------------------------------------------------------- deploy
def _snapshot(sha):
    stamp = datetime.now(timezone.utc).strftime("%Y%m%d-%H%M%S")
    snap_id = f"{SNAPSHOT_PREFIX}{stamp}-{sha[:7]}"
    rds.create_db_snapshot(DBInstanceIdentifier=DB_INSTANCE,
                           DBSnapshotIdentifier=snap_id)
    # Wait until it is complete (small database: usually 1-5 minutes).
    rds.get_waiter("db_snapshot_available").wait(
        DBSnapshotIdentifier=snap_id,
        WaiterConfig={"Delay": 15, "MaxAttempts": 44})
    _prune_snapshots()
    return snap_id


def _prune_snapshots():
    snaps = rds.describe_db_snapshots(
        DBInstanceIdentifier=DB_INSTANCE, SnapshotType="manual")["DBSnapshots"]
    ours = sorted(
        (s for s in snaps
         if s["DBSnapshotIdentifier"].startswith(SNAPSHOT_PREFIX)
         and s.get("Status") == "available"),
        key=lambda s: s["SnapshotCreateTime"], reverse=True)
    for old in ours[KEEP_SNAPSHOTS:]:
        rds.delete_db_snapshot(DBSnapshotIdentifier=old["DBSnapshotIdentifier"])


def _current_service():
    services = ecs.describe_services(cluster=CLUSTER, services=[SERVICE])["services"]
    if not services or services[0]["status"] != "ACTIVE":
        raise Refused(409, f"ECS service {SERVICE} not found; run ecs-only-setup.sh")
    return services[0]


def _new_task_definition(current_arn, sha):
    td = ecs.describe_task_definition(taskDefinition=current_arn)["taskDefinition"]
    for container in td["containerDefinitions"]:
        if container["name"] in DEPLOYED_CONTAINERS:
            repo = container["image"].rsplit(":", 1)[0]
            container["image"] = f"{repo}:{sha}"
    keep = ("family", "taskRoleArn", "executionRoleArn", "networkMode",
            "containerDefinitions", "volumes", "requiresCompatibilities",
            "cpu", "memory", "runtimePlatform")
    params = {k: td[k] for k in keep if k in td}
    return ecs.register_task_definition(**params)["taskDefinition"]["taskDefinitionArn"]


def deploy(request):
    sha = str(request.get("sha", ""))
    if not re.fullmatch(r"[0-9a-f]{40}", sha):
        raise Refused(400, "sha must be a full 40-character commit id")
    service = _current_service()
    snapshot = _snapshot(sha)
    new_arn = _new_task_definition(service["taskDefinition"], sha)
    ecs.update_service(cluster=CLUSTER, service=SERVICE, taskDefinition=new_arn)
    return {"taskDefinition": new_arn, "snapshot": snapshot,
            "desiredCount": service["desiredCount"]}


# ---------------------------------------------------------------- status
def status(request):
    wanted = request.get("taskDefinition", "")
    service = _current_service()
    primary = next((d for d in service["deployments"] if d["status"] == "PRIMARY"), {})
    state = primary.get("rolloutState", "UNKNOWN")
    if wanted and primary.get("taskDefinition") != wanted:
        # The circuit breaker went back to the previous version.
        state = "ROLLED_BACK"
    return {
        "rollout": state,
        "reason": primary.get("rolloutStateReason", ""),
        "taskDefinition": primary.get("taskDefinition"),
        "desired": service["desiredCount"],
        "running": service["runningCount"],
        "events": [f'{e["createdAt"]} {e["message"]}' for e in service["events"][:6]],
    }


# ---------------------------------------------------------------- power
def _set_limits(low, high):
    scaling.register_scalable_target(
        ServiceNamespace="ecs", ResourceId=f"service/{CLUSTER}/{SERVICE}",
        ScalableDimension="ecs:service:DesiredCount",
        MinCapacity=low, MaxCapacity=high)


def power(request):
    state = request.get("state")
    if state not in ("on", "off"):
        raise Refused(400, "state must be on or off")
    note = ""
    low, high, desired = (MIN_TASKS, MAX_TASKS, MIN_TASKS) if state == "on" else (0, 0, 0)
    try:
        _set_limits(low, high)
    except Exception as error:  # auto scaling not allowed: plain task count
        note = f"auto scaling not changed ({error.__class__.__name__})"
    ecs.update_service(cluster=CLUSTER, service=SERVICE, desiredCount=desired)
    return {"state": state, "desired": desired, "note": note}


ACTIONS = {"deploy": deploy, "status": status, "power": power}


def lambda_handler(event, context):
    try:
        request = _read_request(event)
        action = ACTIONS.get(request.get("action"))
        if action is None:
            raise Refused(400, "unknown action")
        return _reply(200, action(request))
    except Refused as refused:
        return _reply(refused.status, {"error": str(refused)})
    except Exception as error:  # report, never leak the secret
        return _reply(500, {"error": f"{error.__class__.__name__}: {error}"})
