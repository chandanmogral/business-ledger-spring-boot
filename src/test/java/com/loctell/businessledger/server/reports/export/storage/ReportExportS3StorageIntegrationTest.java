package com.loctell.businessledger.server.reports.export.storage;

import com.loctell.businessledger.server.reports.export.ReportExportProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.localstack.LocalStackContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Tag("integration")
@Testcontainers
class ReportExportS3StorageIntegrationTest {

  private static final String BUCKET = "report-exports-test";

  @Container
  static LocalStackContainer localstack =
          new LocalStackContainer(DockerImageName.parse("localstack/localstack:4.2.0")).withServices(LocalStackContainer.Service.S3);

  S3Client s3Client;
  S3ReportExportStorage storage;
  UUID orgId = UUID.randomUUID();
  UUID jobId = UUID.randomUUID();
  UUID claimToken = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    s3Client =
            S3Client.builder()
                    .endpointOverride(localstack.getEndpointOverride(LocalStackContainer.Service.S3))
                    .credentialsProvider(
                            StaticCredentialsProvider.create(
                                    AwsBasicCredentials.create(localstack.getAccessKey(), localstack.getSecretKey())))
                    .region(Region.of(localstack.getRegion()))
                    .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                    .build();
    s3Client.createBucket(CreateBucketRequest.builder().bucket(BUCKET).build());
    ReportExportProperties properties =
            new ReportExportProperties(
                    ReportExportProperties.STORAGE_TYPE_S3,
                    "./unused",
                    300,
                    72,
                    100_000,
                    false,
                    60_000,
                    BUCKET,
                    localstack.getRegion(),
                    localstack.getEndpointOverride(LocalStackContainer.Service.S3).toString(),
                    localstack.getAccessKey(),
                    localstack.getSecretKey());
    storage = new S3ReportExportStorage(properties, s3Client);
  }

  @AfterEach
  void tearDown() {
    if (s3Client != null) {
      s3Client.close();
    }
  }

  @Test
  void uploadPublishReadAndDeleteAttemptArtifacts() throws IOException {
    try (var out = storage.openTempWriteStream(orgId, jobId, claimToken, "csv")) {
      out.write("ledger_id,amount\n".getBytes(StandardCharsets.UTF_8));
      out.write("x,1\n".getBytes(StandardCharsets.UTF_8));
    }
    storage.publishTempArtifact(orgId, jobId, claimToken, "csv");
    String finalKey = ReportExportStorage.finalStorageKey(jobId, claimToken, "csv");
    assertThat(storage.artifactExists(orgId, finalKey)).isTrue();
    assertThat(storage.artifactSizeBytes(orgId, finalKey)).isGreaterThan(0);
    try (InputStream in = storage.openReadStream(orgId, finalKey)) {
      assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).contains("ledger_id");
    }
    storage.deleteAttemptArtifacts(orgId, jobId, claimToken, "csv");
    assertThat(storage.artifactExists(orgId, finalKey)).isFalse();
  }

  @Test
  void missingArtifactThrowsOnRead() {
    assertThatThrownBy(() -> storage.openReadStream(orgId, "missing.csv"))
            .isInstanceOf(IOException.class);
    assertThat(storage.artifactExists(orgId, "missing.csv")).isFalse();
  }

  @Test
  void publishWithoutTempFails() {
    UUID job2 = UUID.randomUUID();
    UUID token2 = UUID.randomUUID();
    assertThatThrownBy(() -> storage.publishTempArtifact(orgId, job2, token2, "csv"))
            .isInstanceOf(IOException.class);
  }
}