FROM python:3.13-alpine AS download
# Official Linux x86_64 musl binary. Verify the pinned npm package integrity.
RUN python - <<'PY'
import urllib.request, hashlib, base64, tarfile, shutil
url = "https://registry.npmjs.org/@openai/codex/-/codex-0.178.0-linux-x64.tgz"
urllib.request.urlretrieve(url,"/tmp/codex.tgz")
with open("/tmp/codex.tgz","rb") as f:
    digest = base64.b64encode(hashlib.file_digest(f, "sha512").digest()).decode()
if digest != "B/+rnXGqC65TJO29PE38R2W/q+fdUe3l/+EMtStML5l2+0RHWO++8U2nOYMz26CYIeXO4b/m6eQluGbi9Upb+g==":
    raise ValueError("Codex package integrity error")
with tarfile.open("/tmp/codex.tgz") as f:
    member = next(m for m in f if m.isfile() and m.name.endswith('/bin/codex'))
    with open("/codex","wb") as out:
        shutil.copyfileobj(f.extractfile(member),out)
PY
FROM python:3.13-alpine AS api
ENV HOME=/tmp PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
RUN mkdir /bridge && chown 10001:10001 /bridge && chmod 700 /bridge
COPY service.py /service.py
WORKDIR /tmp
USER 10001:10001
CMD ["python", "/service.py"]

FROM python:3.13-alpine AS codex
COPY --from=download --chmod=755 /codex /usr/local/bin/
ENV HOME=/tmp CODEX_HOME=/account PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
RUN mkdir /account /bridge && chown 10001:10001 /account /bridge && chmod 700 /account /bridge && codex --version
COPY service.py /service.py
WORKDIR /tmp
USER 10001:10001
CMD ["python", "/service.py"]
