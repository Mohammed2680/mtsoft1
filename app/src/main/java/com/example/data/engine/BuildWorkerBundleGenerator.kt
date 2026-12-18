package com.example.data.engine

import java.io.BufferedOutputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Generates a real, self-hosted, security-isolated Docker Android/Flutter build server package
 * compatible with Release Studio's RemoteBuildClient (`/health`, `/api/v1/build`, `/api/v1/artifacts`).
 */
class BuildWorkerBundleGenerator {

    fun exportWorkerServerZip(outputStream: OutputStream) {
        ZipOutputStream(BufferedOutputStream(outputStream)).use { zos ->
            putText(zos, "Dockerfile", DOCKERFILE)
            putText(zos, "docker-compose.yml", DOCKER_COMPOSE)
            putText(zos, "package.json", PACKAGE_JSON)
            putText(zos, "server.js", SERVER_JS)
            putText(zos, "start.sh", START_SH)
            putText(zos, ".dockerignore", DOCKERIGNORE)
            putText(zos, "README.md", README_MD)
        }
    }

    private fun putText(zos: ZipOutputStream, path: String, content: String) {
        zos.putNextEntry(ZipEntry(path))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    companion object {
        private val DOCKERIGNORE = """
            node_modules
            jobs
            artifacts
            .git
        """.trimIndent() + "\n"

        private val PACKAGE_JSON = """
            {
              "name": "release-studio-build-worker",
              "version": "1.0.0",
              "private": true,
              "main": "server.js",
              "scripts": {
                "start": "node server.js"
              },
              "dependencies": {
                "adm-zip": "^0.5.16",
                "express": "^4.21.2",
                "multer": "^1.4.5-lts.2"
              }
            }
        """.trimIndent() + "\n"

        private val DOCKERFILE = """
            FROM eclipse-temurin:17-jdk-jammy

            ENV DEBIAN_FRONTEND=noninteractive
            ENV ANDROID_HOME=/opt/android-sdk
            ENV ANDROID_SDK_ROOT=/opt/android-sdk
            ENV PATH="${'$'}PATH:${'$'}ANDROID_HOME/cmdline-tools/latest/bin:${'$'}ANDROID_HOME/platform-tools"
            ENV GRADLE_USER_HOME=/tmp/gradle-cache
            ENV PORT=8080

            RUN apt-get update && apt-get install -y --no-install-recommends \
                curl unzip git ca-certificates nodejs npm \
                && rm -rf /var/lib/apt/lists/*

            # Install Android Command-Line Tools & SDK 35
            RUN mkdir -p ${'$'}ANDROID_HOME/cmdline-tools \
                && curl -fsSL https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip -o /tmp/cmdline-tools.zip \
                && unzip -q /tmp/cmdline-tools.zip -d ${'$'}ANDROID_HOME/cmdline-tools \
                && mv ${'$'}ANDROID_HOME/cmdline-tools/cmdline-tools ${'$'}ANDROID_HOME/cmdline-tools/latest \
                && rm -f /tmp/cmdline-tools.zip

            RUN yes | sdkmanager --licenses > /dev/null \
                && sdkmanager "platform-tools" "platforms;android-35" "build-tools;35.0.0"

            # Non-root isolated build user
            RUN useradd -m -u 1001 builder
            WORKDIR /app
            COPY package.json ./
            RUN npm install --omit=dev
            COPY server.js ./

            RUN mkdir -p /tmp/jobs /tmp/artifacts /tmp/gradle-cache \
                && chown -R builder:builder /app /tmp/jobs /tmp/artifacts /tmp/gradle-cache

            USER builder
            EXPOSE 8080
            HEALTHCHECK --interval=30s --timeout=5s --retries=3 \
              CMD curl -fsS http://127.0.0.1:8080/health || exit 1

            CMD ["node", "server.js"]
        """.trimIndent() + "\n"

        private val DOCKER_COMPOSE = """
            services:
              release-studio-worker:
                build: .
                container_name: release-studio-worker
                restart: unless-stopped
                ports:
                  - "8080:8080"
                environment:
                  - PORT=8080
                  - MAX_BUILD_SECONDS=900
                  - MAX_CONCURRENT_JOBS=2
                # Security & Resource Isolation
                security_opt:
                  - no-new-privileges:true
                cap_drop:
                  - ALL
                cpus: "2.0"
                mem_limit: "4g"
                pids_limit: 512
                tmpfs:
                  - /tmp/jobs:rw,nosuid,size=2g
                  - /tmp/artifacts:rw,nosuid,size=1g
        """.trimIndent() + "\n"

        private val SERVER_JS = """
            'use strict';
            const express = require('express');
            const multer = require('multer');
            const AdmZip = require('adm-zip');
            const { spawn, execSync } = require('child_process');
            const crypto = require('crypto');
            const fs = require('fs');
            const path = require('path');

            const PORT = Number(process.env.PORT || 8080);
            const MAX_BUILD_MS = Number(process.env.MAX_BUILD_SECONDS || 900) * 1000;
            const MAX_JOBS = Number(process.env.MAX_CONCURRENT_JOBS || 2);
            const JOBS_DIR = '/tmp/jobs';
            const ARTIFACTS_DIR = '/tmp/artifacts';
            const ARTIFACT_TTL_MS = 30 * 60 * 1000; // Auto-cleanup after 30 minutes

            fs.mkdirSync(JOBS_DIR, { recursive: true });
            fs.mkdirSync(ARTIFACTS_DIR, { recursive: true });

            const app = express();
            const upload = multer({
              dest: JOBS_DIR,
              limits: { fileSize: 150 * 1024 * 1024 }
            });

            let activeJobs = 0;

            function detectTool(cmd) {
              try {
                return execSync(cmd, { stdio: ['ignore', 'pipe', 'pipe'] }).toString().trim().split('\n')[0];
              } catch {
                return null;
              }
            }

            const jdkVersion = detectTool('java -version 2>&1') || 'unknown';
            const flutterVersion = detectTool('flutter --version 2>&1');

            app.get('/health', (_req, res) => {
              res.json({
                status: 'ok',
                service: 'release-studio-worker',
                jdk: jdkVersion,
                androidSdk: fs.existsSync(process.env.ANDROID_HOME || '/opt/android-sdk') ? 'android-35' : 'missing',
                flutter: Boolean(flutterVersion),
                activeJobs,
                maxConcurrentJobs: MAX_JOBS
              });
            });

            function safeExtractZip(zipPath, targetDir) {
              const zip = new AdmZip(zipPath);
              const root = path.resolve(targetDir) + path.sep;
              for (const entry of zip.getEntries()) {
                const resolved = path.resolve(targetDir, entry.entryName);
                if (!resolved.startsWith(root)) {
                  throw new Error('Blocked unsafe ZIP entry path: ' + entry.entryName);
                }
              }
              zip.extractAllTo(targetDir, true);
            }

            function findArtifacts(dir, out = []) {
              if (!fs.existsSync(dir)) return out;
              for (const name of fs.readdirSync(dir)) {
                const full = path.join(dir, name);
                const stat = fs.statSync(full);
                if (stat.isDirectory()) {
                  findArtifacts(full, out);
                } else if (name.endsWith('.apk') || name.endsWith('.aab')) {
                  out.push(full);
                }
              }
              return out;
            }

            function sha256File(filePath) {
              const hash = crypto.createHash('sha256');
              hash.update(fs.readFileSync(filePath));
              return hash.digest('hex');
            }

            function cleanupDir(dir) {
              try { fs.rmSync(dir, { recursive: true, force: true }); } catch {}
            }

            app.post('/api/v1/build', upload.single('source_zip'), (req, res) => {
              if (!req.file) {
                return res.status(400).type('text/plain').send('ERROR: source_zip file is required\n');
              }
              if (activeJobs >= MAX_JOBS) {
                cleanupDir(req.file.path);
                return res.status(429).type('text/plain').send('ERROR: Worker busy — try again shortly\n');
              }

              const jobId = crypto.randomUUID();
              const jobDir = path.join(JOBS_DIR, jobId);
              const jobArtifactsDir = path.join(ARTIFACTS_DIR, jobId);
              fs.mkdirSync(jobDir, { recursive: true });
              fs.mkdirSync(jobArtifactsDir, { recursive: true });

              res.setHeader('Content-Type', 'text/plain; charset=utf-8');
              res.setHeader('Transfer-Encoding', 'chunked');
              res.setHeader('X-Job-Id', jobId);

              const writeLine = (line) => {
                if (!res.writableEnded) res.write(line + '\n');
              };

              activeJobs++;
              let child = null;
              let timedOut = false;

              const cleanup = () => {
                cleanupDir(req.file.path);
                cleanupDir(jobDir);
                activeJobs = Math.max(0, activeJobs - 1);
                setTimeout(() => cleanupDir(jobArtifactsDir), ARTIFACT_TTL_MS);
              };

              try {
                writeLine('[worker] Job ' + jobId + ' started');
                safeExtractZip(req.file.path, jobDir);

                const moduleName = String(req.body.module || 'app').replace(/[^a-zA-Z0-9_\-:]/g, '');
                const rawTasks = String(req.body.task || 'bundleRelease')
                  .split(/\s+/)
                  .map(t => t.replace(/[^a-zA-Z0-9_]/g, ''))
                  .filter(Boolean);
                const gradleTasks = rawTasks.map(t => ':' + moduleName + ':' + t);

                const isFlutter = fs.existsSync(path.join(jobDir, 'pubspec.yaml'));
                let cmd = './gradlew';
                let args = [...gradleTasks, '--no-daemon', '--stacktrace'];

                if (isFlutter) {
                  if (!flutterVersion) {
                    writeLine('ERROR: Flutter SDK is not installed in this container.');
                    cleanup();
                    return res.end();
                  }
                  cmd = 'flutter';
                  args = ['build', 'appbundle', '--release'];
                } else {
                  const gradlew = path.join(jobDir, 'gradlew');
                  if (!fs.existsSync(gradlew)) {
                    writeLine('ERROR: gradlew not found in project root.');
                    cleanup();
                    return res.end();
                  }
                  fs.chmodSync(gradlew, 0o755);
                }

                writeLine('[worker] Running: ' + cmd + ' ' + args.join(' '));
                child = spawn(cmd, args, {
                  cwd: jobDir,
                  env: {
                    ...process.env,
                    GRADLE_USER_HOME: '/tmp/gradle-cache'
                  }
                });

                const timer = setTimeout(() => {
                  timedOut = true;
                  writeLine('ERROR: Build exceeded time limit of ' + (MAX_BUILD_MS / 1000) + 's');
                  child.kill('SIGKILL');
                }, MAX_BUILD_MS);

                child.stdout.on('data', (chunk) => {
                  chunk.toString().split(/\r?\n/).filter(Boolean).forEach(writeLine);
                });
                child.stderr.on('data', (chunk) => {
                  chunk.toString().split(/\r?\n/).filter(Boolean).forEach(writeLine);
                });

                child.on('close', (code) => {
                  clearTimeout(timer);
                  if (!timedOut && code === 0) {
                    const outputs = findArtifacts(path.join(jobDir, isFlutter ? 'build' : moduleName + '/build'));
                    if (outputs.length === 0) {
                      writeLine('WARN: Build finished with exit code 0 but no .apk/.aab files were located.');
                    } else {
                      outputs.forEach((fullPath) => {
                        const fileName = path.basename(fullPath);
                        const dst = path.join(jobArtifactsDir, fileName);
                        fs.copyFileSync(fullPath, dst);
                        const digest = sha256File(dst);
                        writeLine('ARTIFACT_URL:/api/v1/artifacts/' + jobId + '/' + encodeURIComponent(fileName));
                        writeLine('ARTIFACT_SHA256:' + fileName + '=' + digest);
                      });
                      writeLine('BUILD SUCCESSFUL');
                    }
                  } else if (!timedOut) {
                    writeLine('ERROR: Build FAILED with exit code ' + code);
                  }
                  cleanup();
                  res.end();
                });

                req.on('close', () => {
                  if (child && !child.killed && child.exitCode === null) {
                    child.kill('SIGKILL');
                  }
                });
              } catch (err) {
                writeLine('ERROR: ' + (err.message || String(err)));
                cleanup();
                res.end();
              }
            });

            app.get('/api/v1/artifacts/:jobId/:fileName', (req, res) => {
              const jobId = req.params.jobId.replace(/[^a-zA-Z0-9\-]/g, '');
              const fileName = path.basename(req.params.fileName);
              const fullPath = path.join(ARTIFACTS_DIR, jobId, fileName);
              if (!fullPath.startsWith(ARTIFACTS_DIR + path.sep) || !fs.existsSync(fullPath)) {
                return res.status(404).json({ error: 'Artifact expired or not found' });
              }
              res.download(fullPath, fileName);
            });

            app.listen(PORT, '0.0.0.0', () => {
              console.log('Release Studio Build Worker listening on :' + PORT);
            });
        """.trimIndent() + "\n"

        private val START_SH = """
            #!/usr/bin/env bash
            set -e
            echo "Starting isolated Android Release Studio Build Worker on port 8080..."
            docker compose up -d --build
            echo "Health check: http://localhost:8080/health"
        """.trimIndent() + "\n"

        private val README_MD = """
            # Release Studio — Isolated Virtual Build Server

            This self-hosted Docker worker runs **real** Android/Gradle builds in an isolated container
            (non-root user, CPU & RAM limits, `no-new-privileges`, `cap_drop: ALL`, automatic cleanup)
            and connects directly to the **Release Studio** Android app.

            ## 1-Command Start
            ```bash
            docker compose up -d --build
            ```
            Or run:
            ```bash
            chmod +x start.sh && ./start.sh
            ```

            ## Connect from Release Studio
            1. Open the **Build** tab in Release Studio.
            2. Enter your server URL (e.g. `https://builder.yourdomain.com` or `http://<YOUR_LAN_IP>:8080`).
            3. Tap **Test Server** — you should see `Connected` with JDK 17 & Android SDK 35 status.
            4. Tap **Dispatch to Remote Worker** to stream live Gradle logs and download the compiled `.apk`/`.aab`.

            ## Security Recommendation
            Put this container behind an HTTPS reverse proxy (Caddy, Nginx, Cloudflare Tunnel, or Cloud Run)
            when exposing it beyond your local network. Keystore passwords are never logged by the worker.
        """.trimIndent() + "\n"
    }
}
