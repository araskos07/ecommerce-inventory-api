package com.araskos.ecommerce.backup;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** Credentials travel through the child environment, never command arguments or logs. */
public class PgDumpRunner implements DumpRunner {
    private final String url, username, password;
    private final Path executable;

    public PgDumpRunner(String url, String username, String password, String executable) {
        Path path = Path.of(executable);
        if (!path.isAbsolute()) {
            throw new IllegalStateException("The pg_dump path must be absolute");
        }
        this.url = url; this.username = username; this.password = password; this.executable = path;
    }

    @Override public void dump(Path destination) throws Exception {
        if (!url.startsWith("jdbc:postgresql://")) {
            throw new IllegalStateException("Backups require a PostgreSQL JDBC URL with a host");
        }
        URI database = URI.create(url.substring("jdbc:".length()));
        ProcessBuilder builder = new ProcessBuilder(executable.toString(), "--format=custom", "--no-password",
                "--file=" + destination.toAbsolutePath());
        var env = builder.environment();
        env.put("PGHOST", database.getHost());
        env.put("PGPORT", String.valueOf(database.getPort() < 0 ? 5432 : database.getPort()));
        env.put("PGDATABASE", URLDecoder.decode(database.getRawPath().substring(1), StandardCharsets.UTF_8));
        env.put("PGUSER", username); env.put("PGPASSWORD", password);
        env.put("PGCONNECT_TIMEOUT", "30");
        if (database.getRawQuery() != null) {
            for (String item : database.getRawQuery().split("&")) {
                String[] pair = item.split("=", 2);
                String key = switch (pair[0]) {
                    case "sslmode" -> "PGSSLMODE";
                    case "sslrootcert" -> "PGSSLROOTCERT";
                    case "sslcert" -> "PGSSLCERT";
                    case "sslkey" -> "PGSSLKEY";
                    case "currentSchema" -> null; // Dump the entire database, including Flyway and ShedLock.
                    default -> throw new IllegalStateException("Unsupported backup JDBC option; configure a compatible URL");
                };
                if (key != null && pair.length == 2) env.put(key, URLDecoder.decode(pair[1], StandardCharsets.UTF_8));
            }
        }
        // pg_dump diagnostics can contain connection details. Do not inherit or log them.
        builder.redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD);
        Process process = builder.start();
        try {
            if (!process.waitFor(45, TimeUnit.MINUTES)) throw new IllegalStateException("pg_dump timed out");
            if (process.exitValue() != 0) throw new IllegalStateException("pg_dump failed");
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
