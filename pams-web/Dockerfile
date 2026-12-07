# ---- 构建阶段：Node 打包前端 ----
FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
ARG VITE_SUPERDOC_LICENSE_KEY=""
ENV VITE_SUPERDOC_LICENSE_KEY=$VITE_SUPERDOC_LICENSE_KEY
RUN NODE_OPTIONS=--max-old-space-size=4096 npm run build

# ---- 运行阶段：nginx 托管 + 反代后端 ----
FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY nginx-proxy-headers.conf /etc/nginx/concerto-proxy-headers.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
