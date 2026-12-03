# Serves the Seam Financials web app (built on the Mac from the web-app fork: static files, so no emulated build).
# Build context: the web-app repository's dist-seam/browser folder, with the member portal (dist-member/browser) in member/. Same runtime as upstream's image: env.js from env vars.
FROM nginx:1.31.7-alpine3.24
RUN apk upgrade --no-cache && sed -i 's#application/javascript[[:space:]]*js;#application/javascript js mjs;#' /etc/nginx/mime.types
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY browser /usr/share/nginx/html
EXPOSE 80
CMD ["/bin/sh", "-c", "envsubst < /usr/share/nginx/html/assets/env.template.js > /usr/share/nginx/html/assets/env.js && exec nginx -g 'daemon off;'"]
