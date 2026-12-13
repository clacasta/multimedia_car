# Deno: entorno JavaScript que yt-dlp necesita para YouTube (resolver los retos
# de firma y "n"). Se copia solo el binario desde la imagen oficial; versión fijada
# como yt-dlp (ver server/README.md).
ARG DENO_IMAGE=denoland/deno:bin-2.9.9
FROM ${DENO_IMAGE} AS deno

FROM python:3.12-slim

RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg \
    && rm -rf /var/lib/apt/lists/*

COPY --from=deno /deno /usr/local/bin/deno

WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app ./app
COPY panel ./panel

ENV DATA_DIR=/data
EXPOSE 8080
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8080"]
