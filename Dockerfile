FROM python:3.13-alpine
RUN apk add --no-cache ffmpeg
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 RANGEBOOK_DATA=/data
WORKDIR /app
RUN mkdir -p /data && chown 10001:10001 /data
COPY connector/build_windows.py connector/windows.lock connector/
ARG RANGEBOOK_WINDOWS=0
RUN if [ "$RANGEBOOK_WINDOWS" = "1" ]; then python connector/build_windows.py connector/runtime.zip; fi
RUN mkdir /bridge && chown 10001:10001 /bridge && chmod 700 /bridge
COPY server.py monitor.py review.py owner.py phone.py swings.py training.py drills.py performance.py .
COPY connector/rangebook_connector.py connector/rangebook_sim.py connector/start_windows.cmd connector/
COPY engine/store.py engine/
COPY web/ web/
USER 10001:10001
CMD ["python", "server.py", "--container"]
