package com.iemr.tbmja.service;

import com.iemr.tbmja.support.Log;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;

import java.io.InputStream;
import java.util.Map;

/**
 * Reads diagnostic files (chest X-ray image, heatmap) from the S3 bucket MMU-API uploads them to.
 * S3 holds the decrypted file; the object key is {@code tb_diagnostic_document.s3_path}. Uses the clinical
 * assessment module's settings from common_<env>.properties: {@code diagnostic.documents.s3.bucket} and
 * {@code aws.s3.*}. The client is built on first use, and only when the bucket and region are set. Blank access /
 * secret key uses the default AWS credentials chain (env, instance role).
 */
@Service
public class DocumentStoreService {

    /** An open S3 object: stream it to the browser, then close it. */
    public record StoredFile(InputStream body, String contentType, Long length) { }

    private final String bucket;
    private final String region;
    private final String accessKey;
    private final String secretKey;
    private volatile S3Client client;

    public DocumentStoreService(@Value("${diagnostic.documents.s3.bucket:}") String bucket,
                                @Value("${aws.s3.region:}") String region,
                                @Value("${aws.s3.access-key:}") String accessKey,
                                @Value("${aws.s3.secret-key:}") String secretKey) {
        this.bucket = trim(bucket);
        this.region = trim(region);
        this.accessKey = trim(accessKey);
        this.secretKey = trim(secretKey);
    }

    /** False when the bucket or region is not set: the viewer is off (the profile still lists the images). */
    public boolean enabled() {
        return !bucket.isEmpty() && !region.isEmpty();
    }

    /** The object at {@code key}, or null when it is missing or S3 cannot be reached. */
    public StoredFile open(String key) {
        if (!enabled() || key == null || key.isBlank()) return null;
        try {
            ResponseInputStream<GetObjectResponse> in = s3().getObject(
                    GetObjectRequest.builder().bucket(bucket).key(key.trim()).build());
            GetObjectResponse meta = in.response();
            return new StoredFile(in, meta.contentType(), meta.contentLength());
        } catch (NoSuchKeyException e) {
            Log.warn("documents.s3_missing", Map.of("key", key));
            return null;
        } catch (RuntimeException e) {
            Log.warn("documents.s3_error", Map.of("key", key, "error", String.valueOf(e.getMessage())));
            return null;
        }
    }

    private S3Client s3() {
        S3Client c = client;
        if (c != null) return c;
        synchronized (this) {
            if (client == null) {
                client = S3Client.builder()
                        .region(Region.of(region))
                        .credentialsProvider(credentials())
                        .build();
            }
            return client;
        }
    }

    private AwsCredentialsProvider credentials() {
        if (!accessKey.isEmpty() && !secretKey.isEmpty()) {
            return StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey));
        }
        return DefaultCredentialsProvider.create();
    }

    private static String trim(String v) {
        return v == null ? "" : v.trim();
    }

    @PreDestroy
    void close() {
        S3Client c = client;
        if (c != null) c.close();
    }
}
