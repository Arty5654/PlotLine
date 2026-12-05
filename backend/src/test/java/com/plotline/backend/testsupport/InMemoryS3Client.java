package com.plotline.backend.testsupport;

import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A minimal, in-memory implementation of the AWS {@link S3Client} interface for tests.
 *
 * <p>Only the operations that {@code GroceryListService} and {@code AuthService} use are implemented;
 * every other operation keeps the interface's default (which throws). Objects live in a
 * thread-safe map so concurrency tests behave like a shared store.
 *
 * <p>Reads route through the single {@code getObject(request, transformer)} core method,
 * which the SDK's {@code getObject(request)}, {@code getObjectAsBytes(request)} and
 * {@code getObject(Consumer)} overloads all delegate to.
 */
public class InMemoryS3Client implements S3Client {

    private final Map<String, byte[]> store = new ConcurrentHashMap<>();
    private final Map<String, Instant> lastModified = new ConcurrentHashMap<>();

    // ── Test hooks ─────────────────────────────────────────────────────────────

    /** Backdate an object's last-modified time (used to test archived auto-delete). */
    public void setLastModified(String key, Instant when) {
        if (store.containsKey(key)) {
            lastModified.put(key, when);
        }
    }

    public boolean contains(String key) {
        return store.containsKey(key);
    }

    // Objects in the data bucket are stored under their key (what every test expects); objects in any
    // other bucket (the profile photo bucket) under "<bucket>::<key>", so the two stay apart.
    private static final String DATA_BUCKET = "plotline-database-bucket";
    private final Map<String, software.amazon.awssdk.services.s3.model.ObjectCannedACL> acls = new ConcurrentHashMap<>();

    private static String id(String bucket, String key) {
        return bucket == null || bucket.equals(DATA_BUCKET) ? key : bucket + "::" + key;
    }

    public boolean contains(String bucket, String key) {
        return store.containsKey(id(bucket, key));
    }

    /** the canned ACL an object was saved with (e.g. PUBLIC_READ), or null */
    public software.amazon.awssdk.services.s3.model.ObjectCannedACL acl(String bucket, String key) {
        return acls.get(id(bucket, key));
    }

    public int objectCount() {
        return store.size();
    }

    /** Directly seed an object (used to set up edge-case state such as stale data). */
    public void putRaw(String key, byte[] data) {
        store.put(key, data);
        lastModified.put(key, Instant.now());
    }

    /** Directly remove an object without going through the service. */
    public void deleteRaw(String key) {
        store.remove(key);
        lastModified.remove(key);
    }

    // shaped like real S3's error: 404 with a "NoSuchKey" error code
    private static NoSuchKeyException noSuchKey(String key) {
        return (NoSuchKeyException) NoSuchKeyException.builder()
                .statusCode(404)
                .message("No such key: " + key)
                .awsErrorDetails(AwsErrorDetails.builder().errorCode("NoSuchKey").errorMessage("No such key: " + key).build())
                .build();
    }

    // ── SdkClient / AutoCloseable ──────────────────────────────────────────────

    @Override
    public String serviceName() {
        return "s3-in-memory";
    }

    @Override
    public void close() {
        // no-op
    }

    // ── Operations used by GroceryListService ──────────────────────────────────

    @Override
    public PutObjectResponse putObject(PutObjectRequest request, RequestBody body) {
        try (InputStream in = body.contentStreamProvider().newStream()) {
            byte[] data = in.readAllBytes();
            // like real S3: only the declared content length is stored
            Long declared = request.contentLength();
            if (declared != null && declared >= 0 && declared < data.length) {
                data = java.util.Arrays.copyOf(data, declared.intValue());
            }
            String id = id(request.bucket(), request.key());
            store.put(id, data);
            lastModified.put(id, Instant.now());
            if (request.acl() != null) acls.put(id, request.acl()); else acls.remove(id);
            return PutObjectResponse.builder().build();
        } catch (Exception e) {
            throw SdkClientException.create("in-memory putObject failed", e);
        }
    }

    @Override
    public <ReturnT> ReturnT getObject(GetObjectRequest request,
            ResponseTransformer<GetObjectResponse, ReturnT> transformer) {
        byte[] data = store.get(id(request.bucket(), request.key()));
        if (data == null) {
            throw noSuchKey(request.key());
        }
        try {
            GetObjectResponse response = GetObjectResponse.builder()
                    .contentLength((long) data.length)
                    .build();
            return transformer.transform(response, AbortableInputStream.create(new ByteArrayInputStream(data)));
        } catch (Exception e) {
            throw SdkClientException.create("in-memory getObject failed", e);
        }
    }

    @Override
    public DeleteObjectResponse deleteObject(DeleteObjectRequest request) {
        String id = id(request.bucket(), request.key());
        store.remove(id);
        lastModified.remove(id);
        acls.remove(id);
        return DeleteObjectResponse.builder().build();
    }

    @Override
    public ListObjectsV2Response listObjectsV2(ListObjectsV2Request request) {
        String prefix = id(request.bucket(), request.prefix() == null ? "" : request.prefix());
        List<S3Object> contents = new ArrayList<>();
        for (Map.Entry<String, byte[]> entry : store.entrySet()) {
            boolean otherBucket = entry.getKey().contains("::");
            boolean dataBucket = request.bucket() == null || request.bucket().equals(DATA_BUCKET);
            if (entry.getKey().startsWith(prefix) && (!dataBucket || !otherBucket)) {
                contents.add(S3Object.builder()
                        .key(entry.getKey().substring(entry.getKey().indexOf("::") < 0 ? 0 : entry.getKey().indexOf("::") + 2))
                        .size((long) entry.getValue().length)
                        .lastModified(lastModified.getOrDefault(entry.getKey(), Instant.now()))
                        .build());
            }
        }
        return ListObjectsV2Response.builder()
                .contents(contents)
                .keyCount(contents.size())
                .isTruncated(false)
                .build();
    }

    @Override
    public HeadObjectResponse headObject(HeadObjectRequest request) {
        String id = id(request.bucket(), request.key());
        byte[] data = store.get(id);
        if (data == null) {
            throw noSuchKey(request.key());
        }
        return HeadObjectResponse.builder().contentLength((long) data.length)
                .lastModified(lastModified.get(id)).build();
    }
}
