import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

/** Internal migration helper: credentials are read from files, never printed. */
public class PhotoTransfer {
    static String b64(String value) { return Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8)); }
    static String un64(String value) { return new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8); }
    static String hash(byte[] bytes) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
    static boolean exists(S3Client s3, String bucket) {
        try { s3.headBucket(HeadBucketRequest.builder().bucket(bucket).build()); return true; }
        catch (S3Exception e) { if (e.statusCode() == 404) return false; throw e; }
    }
    public static void main(String[] args) throws Exception {
        if (args.length != 5) throw new IllegalArgumentException("mode endpoint bucket credential-directory photo-directory");
        String mode=args[0], bucket=args[2];
        URI endpoint=URI.create(args[1]);
        if (!Set.of("127.0.0.1", "localhost", "::1").contains(endpoint.getHost())) throw new IllegalArgumentException("Only local S3 endpoints are allowed");
        Path secrets=Path.of(args[3]), dir=Path.of(args[4]);
        var credentials=AwsBasicCredentials.create(Files.readString(secrets.resolve("s3-access-key.txt")).trim(), Files.readString(secrets.resolve("s3-secret-key.txt")).trim());
        try (var s3=S3Client.builder().endpointOverride(endpoint).region(Region.US_EAST_1).forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(credentials))
                .httpClientBuilder(Apache5HttpClient.builder().connectionTimeout(Duration.ofSeconds(10)).socketTimeout(Duration.ofSeconds(60)))
                .overrideConfiguration(c -> c.apiCallTimeout(Duration.ofMinutes(2))).build()) {
            if (mode.equals("list-buckets")) {
                for (var entry:s3.listBuckets().buckets()) System.out.println(entry.name());
                return;
            }
            if (mode.equals("probe-new")) {
                if (exists(s3,bucket)) throw new IllegalStateException("Target bucket already exists; refusing overwrite");
                System.out.println("TARGET_BUCKET_ABSENT"); return;
            }
            if (mode.equals("export")) {
                Files.createDirectories(dir.resolve("objects"));
                List<String> inventory=new ArrayList<>();
                if (exists(s3,bucket)) {
                    for (var page:s3.listObjectsV2Paginator(ListObjectsV2Request.builder().bucket(bucket).build())) {
                        for (var object:page.contents()) {
                            var response=s3.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(object.key()).build());
                            byte[] bytes=response.asByteArray();
                            if (bytes.length != object.size()) throw new IllegalStateException("Object size changed during backup");
                            String filename=hash(object.key().getBytes(StandardCharsets.UTF_8))+".bin";
                            Files.write(dir.resolve("objects").resolve(filename),bytes,StandardOpenOption.CREATE_NEW);
                            String type=Objects.requireNonNullElse(response.response().contentType(),"application/octet-stream");
                            inventory.add(b64(object.key())+"\t"+filename+"\t"+hash(bytes)+"\t"+bytes.length+"\t"+b64(type));
                        }
                    }
                }
                Collections.sort(inventory);
                Files.write(dir.resolve("inventory.tsv"),inventory,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
                System.out.println("EXPORTED_OBJECTS="+inventory.size()); return;
            }
            List<String> inventory=Files.readAllLines(dir.resolve("inventory.tsv"),StandardCharsets.UTF_8);
            if (mode.equals("import")) {
                if (exists(s3,bucket)) throw new IllegalStateException("Target bucket already exists; refusing overwrite");
                s3.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
                for (String line:inventory) {
                    var row=line.split("\t",-1);
                    if (row.length != 5 || !row[1].matches("[a-f0-9]{64}\\.bin")) throw new IllegalArgumentException("Invalid inventory");
                    byte[] bytes=Files.readAllBytes(dir.resolve("objects").resolve(row[1]));
                    if (!hash(bytes).equals(row[2]) || bytes.length!=Long.parseLong(row[3])) throw new IllegalStateException("Invalid object checksum");
                    s3.putObject(PutObjectRequest.builder().bucket(bucket).key(un64(row[0])).contentType(un64(row[4])).build(), RequestBody.fromBytes(bytes));
                }
                System.out.println("IMPORTED_OBJECTS="+inventory.size()); return;
            }
            if (mode.equals("verify")) {
                long actual=0;
                for (var page:s3.listObjectsV2Paginator(ListObjectsV2Request.builder().bucket(bucket).build())) actual+=page.contents().size();
                if (actual!=inventory.size()) throw new IllegalStateException("Restored bucket object count differs");
                for (String line:inventory) {
                    var row=line.split("\t",-1);
                    var response=s3.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(un64(row[0])).build());
                    byte[] bytes=response.asByteArray();
                    if (!hash(bytes).equals(row[2]) || bytes.length!=Long.parseLong(row[3]) || !Objects.equals(response.response().contentType(),un64(row[4])))
                        throw new IllegalStateException("Restored object differs from backup");
                }
                System.out.println("VERIFIED_OBJECTS="+inventory.size()); return;
            }
            throw new IllegalArgumentException("Unsupported mode");
        }
    }
}
