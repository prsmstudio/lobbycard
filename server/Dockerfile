FROM python:3.11-slim

# Show print() output in `docker logs` immediately (otherwise it's buffered and you only see Flask's access log)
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

# Start the web server. Trigger generation from the gallery or POST /api/generate.
CMD ["python", "-u", "app.py"]
