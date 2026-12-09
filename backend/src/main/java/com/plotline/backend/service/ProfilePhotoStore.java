package com.plotline.backend.service;

import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import io.github.cdimascio.dotenv.Dotenv;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.ObjectCannedACL;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * Where profile pictures live. They're the only public files, so they get their own bucket
 * (PROFILE_PHOTO_BUCKET, made public by its bucket policy) and the data bucket can block all public
 * access. Pictures saved before the move are copied over the first time they're shown, and the old
 * copy is removed.
 *
 * Without PROFILE_PHOTO_BUCKET (before the bucket exists, and in local runs) pictures stay in the
 * data bucket as public files, as they always were.
 */
@Component
public class ProfilePhotoStore {
    private static final Logger log = LoggerFactory.getLogger(ProfilePhotoStore.class);

    static final String DATA_BUCKET = "plotline-database-bucket";
    static final String BUCKET_SETTING = "PROFILE_PHOTO_BUCKET";

    private final S3Client s3;
    private final String photoBucket; // null: the data bucket, as before
    private final String region;      // the photo bucket's AWS region (AWS_REGION), for its address

    @Autowired
    public ProfilePhotoStore(S3Client s3) {
        this(s3, readSetting(BUCKET_SETTING), readSetting("AWS_REGION"));
        if (photoBucket == null) {
            log.warn("{} is not set: profile pictures are saved as public files in the data bucket", BUCKET_SETTING);
        }
    }

    public ProfilePhotoStore(S3Client s3, String photoBucket) {
        this(s3, photoBucket, null);
    }

    public ProfilePhotoStore(S3Client s3, String photoBucket, String region) {
        this.s3 = s3;
        this.photoBucket = photoBucket == null || photoBucket.isBlank() ? null : photoBucket.trim();
        this.region = region == null || region.isBlank() ? null : region.trim();
    }

    private static String readSetting(String name) {
        String value = System.getenv(name);
        if (value != null && !value.isBlank()) return value;
        return Dotenv.configure().ignoreIfMissing().load().get(name);
    }

    // the photo bucket's regional address works the moment the bucket exists; the short
    // "<bucket>.s3.amazonaws.com" one redirects for up to a day for new buckets outside us-east-1
    private String host() {
        if (separate() && region != null) return bucket() + ".s3." + region + ".amazonaws.com";
        return bucket() + ".s3.amazonaws.com";
    }

    static String key(String user) {
        return "users/" + user + "/profile_pictures/" + user + ".jpg";
    }

    private boolean separate() {
        return photoBucket != null && !photoBucket.equals(DATA_BUCKET);
    }

    private String bucket() {
        return separate() ? photoBucket : DATA_BUCKET;
    }

    /** saves a cleaned JPEG (see ProfilePhotos) as the user's picture */
    public void save(String user, byte[] jpeg) {
        PutObjectRequest.Builder put = PutObjectRequest.builder()
                .bucket(bucket())
                .key(key(user))
                .contentType("image/jpeg");
        // the photo bucket is public through its bucket policy; only the old setup marks each file public
        if (!separate()) put.acl(ObjectCannedACL.PUBLIC_READ);
        s3.putObject(put.build(), RequestBody.fromBytes(jpeg));
        if (separate()) deleteQuietly(DATA_BUCKET, key(user)); // an older picture from before the move
    }

    /**
     * The picture's address, ending in its version ("?v=<time it was saved>"): the file always has the
     * same name, so without it the app kept showing the old picture from its image cache.
     */
    public String url(String user) {
        String key = key(user);
        String url = "https://" + host() + "/" + key;
        Instant saved = savedAt(bucket(), key);
        if (saved == null && separate() && moveOldPicture(user)) {
            saved = savedAt(bucket(), key);
        }
        return saved == null ? url : url + "?v=" + saved.getEpochSecond();
    }

    /**
     * The user took their picture off their profile. Throws if it couldn't be removed from where it's
     * shown, so the app can say so; an older copy in the data bucket goes quietly.
     */
    public void remove(String user) {
        s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket()).key(key(user)).build());
        if (separate()) deleteQuietly(DATA_BUCKET, key(user));
    }

    /** removes the picture from both buckets (account deletion) */
    public void delete(String user) {
        deleteQuietly(DATA_BUCKET, key(user));
        if (separate()) deleteQuietly(photoBucket, key(user));
    }

    // a picture saved before the photo bucket existed: copy it over, then remove the public original
    private boolean moveOldPicture(String user) {
        String key = key(user);
        byte[] old;
        try {
            old = s3.getObjectAsBytes(GetObjectRequest.builder().bucket(DATA_BUCKET).key(key).build()).asByteArray();
        } catch (NoSuchKeyException e) {
            return false; // no picture at all
        } catch (Exception e) {
            log.warn("Couldn't read {}'s old profile picture ({})", user, e.toString());
            return false;
        }
        try {
            s3.putObject(PutObjectRequest.builder().bucket(photoBucket).key(key).contentType("image/jpeg").build(),
                    RequestBody.fromBytes(old));
        } catch (Exception e) {
            log.warn("Couldn't move {}'s profile picture to {} ({})", user, photoBucket, e.toString());
            return false;
        }
        deleteQuietly(DATA_BUCKET, key);
        log.info("Moved {}'s profile picture to the photo bucket", user);
        return true;
    }

    private Instant savedAt(String bucket, String key) {
        try {
            return s3.headObject(b -> b.bucket(bucket).key(key)).lastModified();
        } catch (NoSuchKeyException e) {
            return null;
        } catch (S3Exception e) {
            if (e.statusCode() != 404) log.warn("Profile picture lookup failed ({})", e.toString());
            return null;
        }
    }

    private void deleteQuietly(String bucket, String key) {
        try {
            s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
        } catch (Exception e) {
            log.warn("Couldn't delete {} from {} ({})", key, bucket, e.toString());
        }
    }
}
