package com.enceladus.ai.gennie.ingestions.service;


import org.springframework.ai.document.Document;
import org.springframework.ai.reader.pdf.PagePdfDocumentReader;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class DocumentIngestionService {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionService.class);

    private final VectorStore vectorStore;
    private final Path stateFile;

    @Autowired
    public DocumentIngestionService(
            VectorStore vectorStore,
            @Value("${app.documents.state-file:.document-ingestion-state/processed.properties}") String stateFile) {
        this.vectorStore = vectorStore;
        this.stateFile = Path.of(stateFile);
    }

    public DocumentIngestionService(VectorStore vectorStore) {
        this(vectorStore, ".document-ingestion-state/processed.properties");
    }

    public void ingestCapitals() {
        ingest("classpath:/documents/capitals.pdf");
    }

    public void ingestBoot() {
        ingest("classpath:/documents/spring-boot-guide.pdf");
    }

    private void ingest(String resourcePath) {
        log.info("Starting bundled PDF ingestion: {}", resourcePath);
        List<Document> documents = new PagePdfDocumentReader(resourcePath).read();
        List<Document> chunks = split(documents);
        List<Document> stableChunks = new ArrayList<>(chunks.size());
        for (int index = 0; index < chunks.size(); index++) {
            Document chunk = chunks.get(index);
            Map<String, Object> metadata = new HashMap<>(chunk.getMetadata());
            metadata.put("source", resourcePath);
            stableChunks.add(new Document(stableId(resourcePath, index), chunk.getText(), metadata));
        }
        vectorStore.write(stableChunks);
        log.info("Stored {} bundled chunks in PGVector for {}", stableChunks.size(), resourcePath);
    }

    public synchronized boolean ingestFile(Path pdfFile, String source) throws IOException {
        String contentHash = sha256(pdfFile);
        String encodedSource = encodeSource(source);
        Properties manifest = readManifest();
        String previousHash = manifest.getProperty("hash." + encodedSource);
        if (contentHash.equals(previousHash)) {
            log.debug("Skipping unchanged document {}", source);
            return false;
        }

        log.info("Starting PDF ingestion: {}", source);
        List<Document> documents = new PagePdfDocumentReader(new FileSystemResource(pdfFile)).read();
        log.info("PDF loaded: {} pages/documents from {}", documents.size(), source);

        List<Document> chunks = split(documents);
        log.info("Split {} into {} chunks", source, chunks.size());

        List<Document> stableChunks = new ArrayList<>(chunks.size());
        for (int index = 0; index < chunks.size(); index++) {
            Document chunk = chunks.get(index);
            Map<String, Object> metadata = new HashMap<>(chunk.getMetadata());
            metadata.put("source", source);
            metadata.put("contentSha256", contentHash);
            stableChunks.add(new Document(stableId(source + ":" + contentHash, index), chunk.getText(), metadata));
        }

        vectorStore.write(stableChunks);

        if (previousHash != null) {
            int oldChunkCount = Integer.parseInt(manifest.getProperty("chunks." + encodedSource, "0"));
            List<String> oldIds = new ArrayList<>(oldChunkCount);
            for (int index = 0; index < oldChunkCount; index++) {
                oldIds.add(stableId(source + ":" + previousHash, index));
            }
            if (!oldIds.isEmpty()) {
                vectorStore.delete(oldIds);
            }
        }

        manifest.setProperty("hash." + encodedSource, contentHash);
        manifest.setProperty("chunks." + encodedSource, Integer.toString(stableChunks.size()));
        writeManifest(manifest);
        log.info("Stored {} chunks in PGVector for {}", stableChunks.size(), source);
        return true;
    }

    private String sha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = Files.newInputStream(file)) {
                byte[] buffer = new byte[8192];
                int bytesRead;
                while ((bytesRead = input.read(buffer)) != -1) {
                    digest.update(buffer, 0, bytesRead);
                }
            }
            return java.util.HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private List<Document> split(List<Document> documents) {
        TokenTextSplitter textSplitter = TokenTextSplitter.builder()
                .withChunkSize(500)
                .withMinChunkSizeChars(200)
                .build();
        return textSplitter.split(documents);
    }

    private Properties readManifest() throws IOException {
        Properties properties = new Properties();
        if (Files.exists(stateFile)) {
            try (InputStream input = Files.newInputStream(stateFile)) {
                properties.load(input);
            }
        }
        return properties;
    }

    private void writeManifest(Properties properties) throws IOException {
        Path parent = stateFile.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temporaryFile = Files.createTempFile(parent, "processed-", ".tmp");
        try {
            try (var output = Files.newOutputStream(temporaryFile)) {
                properties.store(output, "Document ingestion state");
            }
            try {
                Files.move(temporaryFile, stateFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException exception) {
                Files.move(temporaryFile, stateFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporaryFile);
        }
    }

    private String encodeSource(String source) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(source.getBytes(StandardCharsets.UTF_8));
    }

    private String stableId(String source, int chunkIndex) {
        byte[] idBytes = (source + ":" + chunkIndex).getBytes(StandardCharsets.UTF_8);
        return UUID.nameUUIDFromBytes(idBytes).toString();
    }
}

