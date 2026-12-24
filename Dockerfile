FROM python:3.12-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    HF_HOME=/tmp/huggingface

RUN apt-get update && apt-get install -y --no-install-recommends \
    ffmpeg \
    libsndfile1 \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY pyproject.toml requirements.txt README.md ./
COPY sawt ./sawt
COPY web ./web
COPY assets ./assets
COPY samples ./samples

RUN pip install --no-cache-dir --upgrade pip && \
    pip install --no-cache-dir torch torchaudio --index-url https://download.pytorch.org/whl/cpu && \
    pip install --no-cache-dir --no-deps -e . && \
    pip install --no-cache-dir \
      "transformers[audio]>=5.27.0" \
      "accelerate>=1.0.0" \
      "fastapi>=0.115.0" \
      "uvicorn[standard]>=0.32.0" \
      "python-multipart>=0.0.12" \
      "soundfile>=0.12.1" \
      "librosa>=0.10.2" \
      "numpy>=1.26.0" \
      "huggingface_hub>=0.26.0" \
      "imageio-ffmpeg>=0.5.1" \
      "httpx>=0.27.0"

EXPOSE 7860

CMD ["sawt-ui", "--host", "0.0.0.0", "--port", "7860", "--preload", "nano"]
