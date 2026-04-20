#!/bin/bash

echo "[INFO] Setting up environment..."
mkdir -p data

echo "[INFO] Building application..."
mvn clean package -DskipTests

echo "[INFO] Application is ready. You can run it with: mvn spring-boot:run"
# Automatically start the app in the background
mvn spring-boot:run &
