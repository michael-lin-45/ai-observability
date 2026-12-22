import java.nio.charset.StandardCharsets;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

// Java 17 source-file launcher. Never load an old helper class from the durable account directory.
class ManualPasswordHash {
    public static void main(String[] args) throws Exception {
        if (args.length != 0) throw new IllegalArgumentException("Expected stdin only");
        String value = new String(System.in.readAllBytes(), StandardCharsets.UTF_8);
        if (value.isBlank() || value.contains("\n") || value.contains("\r"))
            throw new IllegalArgumentException("Invalid manual account input");
        System.out.print("{bcrypt}" + new BCryptPasswordEncoder().encode(value));
    }
}
