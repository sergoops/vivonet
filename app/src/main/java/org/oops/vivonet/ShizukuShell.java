package org.oops.vivonet;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import rikka.shizuku.Shizuku;

/** Runs a command with shell (uid 2000) privileges through Shizuku. */
final class ShizukuShell {

    private ShizukuShell() {
    }

    static Result run(String[] command) {
        Process process = null;
        try {
            process = Shizuku.newProcess(command, null, null);
            final Process current = process;
            final StringBuilder stdout = new StringBuilder();
            final StringBuilder stderr = new StringBuilder();
            Thread outReader = new Thread(() -> drain(current.getInputStream(), stdout), "stdout");
            Thread errReader = new Thread(() -> drain(current.getErrorStream(), stderr), "stderr");
            // Drain concurrently: `cmd phone` writes several KiB, which can
            // otherwise fill the pipe while we block in waitFor().
            outReader.start();
            errReader.start();
            int exitCode = process.waitFor();
            outReader.join();
            errReader.join();
            return new Result(exitCode, stdout.toString(), stderr.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(-1, "", "interrupted");
        } catch (Throwable t) {
            return new Result(-1, "", t.toString());
        } finally {
            if (process != null) process.destroy();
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
