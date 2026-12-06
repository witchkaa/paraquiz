# syntax=docker/dockerfile:1
# Single container: builds the web app and serves it from the Node server (NFR-7).
FROM node:26-alpine AS deps
WORKDIR /app
COPY package.json package-lock.json ./
COPY packages/shared/package.json packages/shared/
COPY apps/server/package.json apps/server/
COPY apps/web/package.json apps/web/
RUN npm ci

FROM deps AS build
COPY . .
RUN npm run build -w @paraquiz/web

FROM node:26-alpine AS runtime
ENV NODE_ENV=production PORT=3000 DATA_DIR=/data/quizzes
WORKDIR /app
COPY --from=deps /app/node_modules ./node_modules
COPY package.json ./
COPY packages/shared ./packages/shared
COPY apps/server ./apps/server
COPY --from=build /app/apps/web/dist ./apps/web/dist
RUN mkdir -p /data && chown node:node /data
VOLUME ["/data"]
EXPOSE 3000
USER node
CMD ["npx", "tsx", "apps/server/src/main.ts"]
