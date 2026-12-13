package com.enceladus.ai.gennie.ingestions.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.stream.Stream;

@Component
public class DocumentDirectoryPoller {

    private static final Logger log = LoggerFactory.getLogger(DocumentDirectoryPoller.class);

    private final DocumentIngestionService ingestionService;
    private final Path documentsDirectory;
    private final Path readinessFile;
    private final Duration minimumFileAge;

    public DocumentDirectoryPoller(
            DocumentIngestionService ingestionService,
            @Value("${app.documents.directory:./documents/inbox}") String documentsDirectory,
            @Value("${app.documents.ready-file:/tmp/documents-ingestion-ready}") String readinessFile,
            @Value("${app.documents.minimum-file-age:PT1M}") Duration minimumFileAge) {
        this.ingestionService = ingestionService;
        this.documentsDirectory = Path.of(documentsDirectory);
        this.readinessFile = Path.of(readinessFile);
        this.minimumFileAge = minimumFileAge;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void initialScan() {
        scanDirectory();
    }

    @Scheduled(
            fixedDelayString = "${app.documents.poll-interval-ms:300000}",
            initialDelayString = "${app.documents.poll-interval-ms:300000}")
    public void scheduledScan() {
        scanDirectory();
    }

    private synchronized void scanDirectory() {
        try {
            Files.createDirectories(documentsDirectory);
            int ingested = 0;
            Instant oldestAcceptedTime = Instant.now().minus(minimumFileAge);
            try (Stream<Path> paths = Files.walk(documentsDirectory)) {
                for (Path path : paths
                        .filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                        .filter(file -> file.getFileName().toString().toLowerCase().endsWith(".pdf"))
                        .sorted(Comparator.naturalOrder())
                        .toList()) {
                    if (Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toInstant().isAfter(oldestAcceptedTime)) {
                        log.debug("Skipping recently modified PDF until next poll: {}", path);
                        continue;
                    }
                    String source = "documents/" + documentsDirectory.relativize(path).toString().replace('\\', '/');
                    try {
                        if (ingestionService.ingestFile(path, source)) {
                            ingested++;
                        }
                    } catch (Exception exception) {
                        log.error("Failed to ingest PDF {}. It will be retried on the next poll.", path, exception);
                    }
                }
            }
            Files.createDirectories(readinessFile.toAbsolutePath().getParent());
            Files.writeString(readinessFile, "ready");
            log.info("Document directory scan complete; ingested {} new or updated PDF(s)", ingested);
        } catch (IOException exception) {
            log.error("Could not scan document directory {}; it will be retried.", documentsDirectory, exception);
        }
    }
}
