# Serwis WhatsApp: połączenie jak WhatsApp Web (Baileys). Bez portu na zewnątrz, rozmawia z nim tylko backend.
FROM node:24-slim
WORKDIR /app
ENV NODE_ENV=production
COPY package.json package-lock.json ./
# Bez skryptów instalacyjnych: sharp ma gotowe pliki dla Linuksa w zależnościach opcjonalnych.
RUN npm ci --omit=dev --ignore-scripts && npm cache clean --force
COPY src src
# Dane logowania do WhatsApp (wolumen w deploy/docker-compose.yml przejmuje własność folderu).
RUN install -d -o node -g node -m 700 /data
ENV DATA_DIR=/data
USER node
EXPOSE 3000
CMD ["node", "src/server.js"]
