package org.oops.vivonet;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;

/** Runs a command with shell (uid 2000) privileges through Shizuku. */
final class ShizukuShell {

    private static final long WAIT_TIMEOUT_MS = 5000L;
    private static final long JOIN_TIMEOUT_MS = 2000L;

    private ShizukuShell() {
    }

    static Result run(String[] command) {
        Process process = null;
        InputStream outStream = null;
        InputStream errStream = null;
        try {
            process = Shizuku.newProcess(command, null, null);
            outStream = process.getInputStream();
            errStream = process.getErrorStream();
            final Process current = process;
            final InputStream out = outStream;
            final InputStream err = errStream;
            final StringBuilder stdout = new StringBuilder();
            final StringBuilder stderr = new StringBuilder();
            Thread outReader = new Thread(() -> drain(out, stdout), "stdout");
            Thread errReader = new Thread(() -> drain(err, stderr), "stderr");
            outReader.start();
            errReader.start();
            boolean finished = current.waitFor(WAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (!finished) {
                current.destroy();
                finished = current.waitFor(WAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            }
            outReader.join(JOIN_TIMEOUT_MS);
            errReader.join(JOIN_TIMEOUT_MS);
            int exitCode = -1;
            if (finished) {
                try {
                    exitCode = current.exitValue();
                } catch (IllegalThreadStateException ignored) {
                    // Process still alive after destroy+waitFor.
                }
            }
            return new Result(exitCode, stdout.toString(), stderr.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(-1, "", "interrupted");
        } catch (Throwable t) {
            return new Result(-1, "", t.toString());
        } finally {
            closeQuietly(outStream);
            closeQuietly(errStream);
            if (process != null) process.destroy();
        }
    }

    private static void closeQuietly(InputStream stream) {
        if (stream != null) {
            try {
                stream.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void drain(InputStream stream, StringBuilder target) {
        byte[] buffer = new byte[8192];
        try {
            int read;
            while ((read = stream.read(buffer)) != -1) {
                target.append(new String(buffer, 0, read, StandardCharsets.UTF_8));
            }
        } catch (IOException ignored) {
            // Process died; whatever was read is kept.
        }
    }

    static final class Result {
        final int exitCode;
        final String stdout;
        final String stderr;

        Result(int exitCode, String stdout, String stderr) {
            this.exitCode = exitCode;
            this.stdout = stdout;
            this.stderr = stderr;
        }
    }
}
