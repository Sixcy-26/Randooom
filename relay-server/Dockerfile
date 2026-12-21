FROM node:20-alpine
WORKDIR /app
COPY package.json ./
RUN npm install --omit=dev
COPY server.js ./
ENV PORT=15002
EXPOSE 15002
CMD ["node", "server.js"]
