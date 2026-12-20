FROM python:3.11-slim
WORKDIR /app
RUN pip install --no-cache-dir 'flask>=3.1,<4' 'requests>=2.32,<3' 'gunicorn>=23,<27'
COPY service.py .
USER 65534:65534
EXPOSE 8080
CMD ["gunicorn", "-b", "0.0.0.0:8080", "-w", "1", "--threads", "8", "service:app"]
