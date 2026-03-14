FROM python:3.11-slim

WORKDIR /app

# Install PyTorch CPU-only first (large, separate layer for cache efficiency)
RUN pip install --no-cache-dir torch==2.2.2 --index-url https://download.pytorch.org/whl/cpu

# Install remaining dependencies
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY . .

RUN addgroup --system app && adduser --system --group app
USER app

EXPOSE 8001

CMD ["python", "-m", "uvicorn", "detector:app", "--host", "0.0.0.0", "--port", "8001", "--workers", "2"]
