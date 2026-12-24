# syntax=docker/dockerfile:1
#
# The local edge: the production build behind nginx, the way CloudFront will serve it (A8).
# nginx serves the static files and sends /api/ to the API; the security headers come from
# security-headers.json through scripts/security-headers.mjs. In AWS this image is not used:
# the same files go to S3, and the same headers into a CloudFront response headers policy.

FROM node:24.23.0-bookworm-slim@sha256:f3690d9da7fcdea20facb2f14f08cbd0f6e442164d8b4bae44f11e850597b48f AS build
WORKDIR /app
COPY package.json package-lock.json .npmrc .nvmrc ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY . .
RUN npx ng build && mkdir -p dist/edge \
  && node scripts/security-headers.mjs dist/timeledger/browser dist/edge

FROM nginxinc/nginx-unprivileged:1.31.7-alpine@sha256:b5047b9b76845eac124358373c6852377c52e4b05834a47647e955dd91cb8f1e
COPY edge/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist/edge/*.conf /etc/nginx/edge/
COPY --from=build /app/dist/edge/headers.json /etc/nginx/edge/
COPY --from=build /app/dist/timeledger/browser /usr/share/nginx/html
# The same user as the API image; nginx writes only to /tmp (pid, temporary files).
USER 10001:10001
EXPOSE 8000
