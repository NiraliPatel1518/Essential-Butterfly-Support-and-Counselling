#!/usr/bin/env python3
"""Send one signed request to the ECS deployer (deploy/ecs/deployer).

Used by .github/workflows/deploy.yml and site-power.yml. Reads:
  DEPLOY_URL     the deployer's function URL (repository variable)
  DEPLOY_SECRET  the shared secret (repository secret; never printed)

Usage:
  ecs-call.py deploy <commit-sha>
  ecs-call.py status <task-definition-arn>
  ecs-call.py power on|off

Prints the JSON answer. Exit code 0 = HTTP 200, otherwise 1.
"""
import hashlib
import hmac
import json
import os
import sys
import time
import urllib.error
import urllib.request


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    action, value = sys.argv[1], sys.argv[2]
    field = {"deploy": "sha", "status": "taskDefinition", "power": "state"}.get(action)
    if field is None:
        sys.exit(__doc__)
    url = os.environ.get("DEPLOY_URL", "").strip()
    secret = os.environ.get("DEPLOY_SECRET", "").strip()
    if not url.startswith("https://") or not secret:
        sys.exit("DEPLOY_URL (variable) or DEPLOY_SECRET (secret) is not set.")

    body = json.dumps({"action": action, field: value, "ts": int(time.time())})
    signature = hmac.new(secret.encode(), body.encode(), hashlib.sha256).hexdigest()
    request = urllib.request.Request(
        url, data=body.encode(), method="POST",
        headers={"Content-Type": "application/json", "X-Signature": signature})
    try:
        with urllib.request.urlopen(request, timeout=900) as response:
            print(response.read().decode())
            return 0
    except urllib.error.HTTPError as error:
        print(error.read().decode() or f"HTTP {error.code}")
        return 1
    except urllib.error.URLError as error:
        print(json.dumps({"error": f"deployer not reachable: {error.reason}. "
                                   "Is the AWS Academy lab started?"}))
        return 1


if __name__ == "__main__":
    sys.exit(main())
