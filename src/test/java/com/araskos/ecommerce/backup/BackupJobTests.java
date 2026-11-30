package com.araskos.ecommerce.backup;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import java.nio.file.*;
import java.time.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class BackupJobTests {
    final Instant now = Instant.parse("2026-11-30T03:17:00Z");

    @Test void unconfiguredJobDoesNotRunOrCreateClient() {
        assertThat(new BackupConfig().backupJob(new MockEnvironment())).isNull();
        var runner = mock(DumpRunner.class);
        new BackupJob(runner, null, "", 30, Clock.fixed(now, ZoneOffset.UTC)).run();
        verifyNoInteractions(runner);
        assertThat(new BackupConfig().backupJob(new MockEnvironment()
                .withProperty("app.backup.s3.bucket", "partial"))).isNull();
    }

    @Test void uploadsCustomDumpBeforePruningOnlyOldBackupsAcrossPagesAndDeletesTemporaryFile() throws Exception {
        var s3 = mock(S3Client.class);
        var temporary = new AtomicReference<Path>();
        DumpRunner runner = path -> { temporary.set(path); Files.writeString(path, "PGDMP-fake"); };
        when(s3.listObjectsV2(any(ListObjectsV2Request.class))).thenReturn(
                ListObjectsV2Response.builder().isTruncated(true).nextContinuationToken("page2").contents(
                        object("depotly-backups/old.dump", now.minus(Duration.ofDays(31))),
                        object("depotly-backups/current.dump", now),
                        object("unrelated/old.dump", Instant.EPOCH),
                        object("depotly-backups/readme.txt", Instant.EPOCH),
                        object("depotly-backups/boundary.dump", now.minus(Duration.ofDays(30)))).build(),
                ListObjectsV2Response.builder().isTruncated(false).contents(
                        object("depotly-backups/older.dump", Instant.EPOCH)).build());
        new BackupJob(runner, s3, "backups", 30, Clock.fixed(now, ZoneOffset.UTC)).run();
        var put = ArgumentCaptor.forClass(PutObjectRequest.class);
        var body = ArgumentCaptor.forClass(RequestBody.class);
        var order = inOrder(s3);
        order.verify(s3).putObject(put.capture(), body.capture());
        assertThat(put.getValue().bucket()).isEqualTo("backups");
        assertThat(put.getValue().key()).startsWith("depotly-backups/").endsWith(".dump");
        order.verify(s3).listObjectsV2(any(ListObjectsV2Request.class));
        order.verify(s3).deleteObject(DeleteObjectRequest.builder().bucket("backups").key("depotly-backups/old.dump").build());
        order.verify(s3).listObjectsV2(ListObjectsV2Request.builder().bucket("backups").prefix("depotly-backups/")
                .continuationToken("page2").build());
        order.verify(s3).deleteObject(DeleteObjectRequest.builder().bucket("backups").key("depotly-backups/older.dump").build());
        verify(s3, times(2)).deleteObject(any(DeleteObjectRequest.class));
        assertThat(Files.exists(temporary.get())).isFalse();
    }

    @Test void failedDumpNeverUploadsOrPrunesAndStillRemovesTemporaryFile() throws Exception {
        var s3 = mock(S3Client.class);
        var temporary = new AtomicReference<Path>();
        new BackupJob(path -> { temporary.set(path); throw new IllegalStateException("private diagnostic"); },
                s3, "backups", 30, Clock.fixed(now, ZoneOffset.UTC)).run();
        verifyNoInteractions(s3);
        assertThat(Files.exists(temporary.get())).isFalse();
    }

    @Test void failedUploadNeverPrunes() {
        var s3 = mock(S3Client.class);
        when(s3.putObject(any(PutObjectRequest.class), any(RequestBody.class))).thenThrow(new IllegalStateException());
        new BackupJob(path -> Files.writeString(path, "PGDMP"), s3, "backups", 30, Clock.fixed(now, ZoneOffset.UTC)).run();
        verify(s3, never()).listObjectsV2(any(ListObjectsV2Request.class));
    }

    S3Object object(String key, Instant modified) { return S3Object.builder().key(key).lastModified(modified).build(); }
}
