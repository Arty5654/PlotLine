package com.plotline.backend.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.plotline.backend.testsupport.InMemoryS3Client;

import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.model.ObjectCannedACL;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

class ProfilePhotoStoreTest {

    private static final String DATA = ProfilePhotoStore.DATA_BUCKET;
    private static final String PHOTOS = "plotline-profile-photos";
    private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, 1, 2, 3};

    private final InMemoryS3Client s3 = new InMemoryS3Client();
    private final ProfilePhotoStore store = new ProfilePhotoStore(s3, PHOTOS);
    private final String key = ProfilePhotoStore.key("amy");

    private void oldPublicPicture() {
        s3.putObject(PutObjectRequest.builder().bucket(DATA).key(key).acl(ObjectCannedACL.PUBLIC_READ).build(),
                RequestBody.fromBytes(JPEG));
    }

    @Test
    void newPicturesGoToThePhotoBucketWithNoPublicMark() {
        oldPublicPicture();
        store.save("amy", JPEG);

        assertThat(s3.contains(PHOTOS, key)).isTrue();
        assertThat(s3.acl(PHOTOS, key)).isNull(); // public only through the photo bucket's policy
        assertThat(s3.contains(DATA, key)).as("the old public copy is gone").isFalse();
        assertThat(store.url("amy")).startsWith("https://" + PHOTOS + ".s3.amazonaws.com/" + key + "?v=");
    }

    @Test
    void oldPicturesMoveOverWhenFirstShown() {
        oldPublicPicture();

        String url = store.url("amy");

        assertThat(url).startsWith("https://" + PHOTOS + ".s3.amazonaws.com/" + key + "?v=");
        assertThat(s3.contains(PHOTOS, key)).isTrue();
        assertThat(s3.contains(DATA, key)).isFalse();
        assertThat(store.url("amy")).isEqualTo(url);
    }

    @Test
    void noPictureStaysNoPicture() {
        assertThat(store.url("amy")).isEqualTo("https://" + PHOTOS + ".s3.amazonaws.com/" + key);
        assertThat(s3.objectCount()).isZero();
    }

    @Test
    void removingTakesThePictureOffBothBuckets() {
        oldPublicPicture();
        store.save("amy", JPEG);
        oldPublicPicture(); // a stray old copy too

        store.remove("amy");

        assertThat(s3.contains(PHOTOS, key)).isFalse();
        assertThat(s3.contains(DATA, key)).isFalse();
        assertThat(store.url("amy")).doesNotContain("?v="); // and an old copy doesn't come back
    }

    @Test
    void deletingRemovesBothCopies() {
        oldPublicPicture();
        s3.putObject(PutObjectRequest.builder().bucket(PHOTOS).key(key).build(), RequestBody.fromBytes(JPEG));

        store.delete("amy");

        assertThat(s3.contains(DATA, key)).isFalse();
        assertThat(s3.contains(PHOTOS, key)).isFalse();
    }

    @Test
    void addressUsesThePhotoBucketsRegion() {
        ProfilePhotoStore ohio = new ProfilePhotoStore(s3, PHOTOS, "us-east-2");
        ohio.save("amy", JPEG);
        assertThat(ohio.url("amy")).startsWith("https://" + PHOTOS + ".s3.us-east-2.amazonaws.com/" + key + "?v=");
    }

    @Test
    void withoutThePhotoBucketNothingChanges() {
        ProfilePhotoStore before = new ProfilePhotoStore(s3, null);
        before.save("amy", JPEG);

        assertThat(s3.contains(DATA, key)).isTrue();
        assertThat(s3.acl(DATA, key)).isEqualTo(ObjectCannedACL.PUBLIC_READ);
        assertThat(before.url("amy")).startsWith("https://" + DATA + ".s3.amazonaws.com/" + key + "?v=");
    }
}
