# ---- 构建阶段：Node 打包前端 ----
FROM node:22-alpine@sha256:4e5e4d771c83a7427bf92fa7706b43a3bb0e0374ff2583319a4af2e46e05e694 AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
ARG VITE_SUPERDOC_LICENSE_KEY=""
ENV VITE_SUPERDOC_LICENSE_KEY=$VITE_SUPERDOC_LICENSE_KEY
RUN NODE_OPTIONS=--max-old-space-size=4096 npm run build

# ---- 运行阶段：nginx 托管 + 反代后端 ----
FROM nginx:1.27-alpine@sha256:65645c7bb6a0661892a8b03b89d0743208a18dd2f3f17a54ef4b76fb8e2f2a10
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY nginx-proxy-headers.conf /etc/nginx/concerto-proxy-headers.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
