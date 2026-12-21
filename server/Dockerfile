FROM python:3.11-slim

# Flush generation progress to docker logs immediately.
ENV PYTHONUNBUFFERED=1

# System dependencies for Pillow
RUN apt-get update && apt-get install -y \
    libfreetype6-dev \
    libjpeg-dev \
    libpng-dev \
    tzdata \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app.py gallery.py wallpaper_engine.py ./
COPY fonts/ fonts/
COPY icons/ icons/

# Create directories
RUN mkdir -p output data

EXPOSE 5000

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
    CMD ["python", "-c", "from urllib.request import urlopen; urlopen('http://127.0.0.1:5000/api/themes/list', timeout=3).close()"]

# One worker shares the gallery's in-memory generation lock across requests.
CMD ["gunicorn", "--bind", "0.0.0.0:5000", "--workers", "1", "--worker-class", "gthread", "--threads", "4", "app:app"]
