FROM python:3.12-slim-bookworm
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 RANGEBOOK_DATA=/data HOME=/tmp \
    OMP_NUM_THREADS=2 OPENBLAS_NUM_THREADS=1 OPENCV_FOR_THREADS_NUM=1
WORKDIR /app
RUN apt-get update && apt-get install -y --no-install-recommends \
    ffmpeg libgl1 libglib2.0-0 libportaudio2 intel-opencl-icd ocl-icd-libopencl1 && \
    rm -rf /var/lib/apt/lists/*
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
ADD --checksum=sha256:59929e1d1ee95287735ddd833b19cf4ac46d29bc7afddbbf6753c459690d574a https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/1/pose_landmarker_lite.task /app/lite.task
RUN chmod 444 lite.task && python -m zipfile -e lite.task /app/models && mkdir -p /data && chown 10001:10001 /data
COPY *.py .
USER 10001:10001
CMD ["python","worker.py"]
