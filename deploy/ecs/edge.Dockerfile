# "edge" container for Amazon ECS: Caddy with our Caddyfile (HTTPS front door).
# Built and published by the "Publish Docker Images" job in ci-cd.yml:
#   docker build -f deploy/ecs/edge.Dockerfile deploy/ecs
FROM caddy:2.10-alpine

COPY Caddyfile /etc/caddy/Caddyfile

# 80 = HTTP (health check + redirect + Let's Encrypt), 443 = HTTPS.
EXPOSE 80 443

# Fail the image build (and so CI) if the Caddyfile has a mistake.
RUN SITE_HOST=example.org caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile
