package com.araskos.ecommerce.backup;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

public class BackupJob {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BackupJob.class);
    static final String PREFIX = "depotly-backups/";
    private final DumpRunner runner;
    private final S3Client s3;
    private final String bucket;
    private final int retentionDays;
    private final Clock clock;

    public BackupJob(DumpRunner runner, S3Client s3, String bucket, int retentionDays, Clock clock) {
        if (retentionDays < 1) throw new IllegalArgumentException("Backup retention must be positive");
        this.runner = runner; this.s3 = s3; this.bucket = bucket;
        this.retentionDays = retentionDays; this.clock = clock;
    }

    @Scheduled(cron = "${app.backup.cron:0 17 3 * * *}", zone = "UTC")
    @SchedulerLock(name = "databaseBackup", lockAtMostFor = "PT2H", lockAtLeastFor = "PT1M")
    public void run() {
        if (s3 == null) return;
        Path dump = null;
        try {
            dump = Files.createTempFile("depotly-backup-", ".dump");
            runner.dump(dump);
            if (Files.size(dump) == 0) throw new IllegalStateException("Empty database dump");
            String key = PREFIX + clock.instant().toString().replace(':', '-') + "-" + UUID.randomUUID() + ".dump";
            s3.putObject(PutObjectRequest.builder().bucket(bucket).key(key)
                    .contentType("application/octet-stream").build(), RequestBody.fromFile(dump));
            prune();
            log.info("Database backup uploaded and retention applied");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("Database backup interrupted");
        } catch (Exception e) {
            // Do not log SDK/process exception messages: they can contain credentials or signed URLs.
            log.error("Database backup failed; check database and backup storage connectivity and permissions");
        } finally {
            if (dump != null) try { Files.deleteIfExists(dump); }
            catch (Exception ignored) { log.warn("Could not remove temporary database dump"); }
        }
    }

    private void prune() {
        Instant cutoff = clock.instant().minus(Duration.ofDays(retentionDays));
        long deadline = System.nanoTime() + Duration.ofMinutes(15).toNanos();
        String continuation = null;
        do {
            if (System.nanoTime() > deadline) throw new IllegalStateException("Retention timed out");
            var page = s3.listObjectsV2(ListObjectsV2Request.builder().bucket(bucket).prefix(PREFIX)
                    .continuationToken(continuation).build());
            for (var object : page.contents()) {
                if (System.nanoTime() > deadline) throw new IllegalStateException("Retention timed out");
                if (object.key().startsWith(PREFIX) && object.key().endsWith(".dump")
                        && object.lastModified() != null && object.lastModified().isBefore(cutoff)) {
                    s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(object.key()).build());
                }
            }
            continuation = Boolean.TRUE.equals(page.isTruncated()) ? page.nextContinuationToken() : null;
        } while (continuation != null);
    }
}
