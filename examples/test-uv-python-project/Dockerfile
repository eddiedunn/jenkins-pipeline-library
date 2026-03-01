FROM python:3.11-slim
WORKDIR /app
COPY dist/*.whl /app/
RUN pip install /app/*.whl
CMD ["python", "-m", "example_app"]
