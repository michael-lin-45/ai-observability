import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;

/** Read-only whole-table fingerprints; no plaintext row values or credentials are printed. */
class DatabaseLogicalSnapshot {
    private static void field(MessageDigest digest, String value) {
        byte[] bytes = value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
        digest.update((byte) (value == null ? 0 : 1));
        digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
        digest.update(bytes);
    }
    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !args[0].contains("ACCESS_MODE_DATA=r") || !args[0].contains("IFEXISTS=TRUE"))
            throw new IllegalArgumentException("Existing read-only database required");
        try (Connection connection = DriverManager.getConnection(args[0], "sa", "")) {
            List<String> tables = new ArrayList<>();
            try (var statement = connection.createStatement(); var rows = statement.executeQuery(
                    "SELECT table_name FROM information_schema.tables WHERE table_schema=SCHEMA() AND table_type='BASE TABLE' ORDER BY table_name")) {
                while (rows.next()) tables.add(rows.getString(1));
            }
            System.out.println("table\trows\tsha256");
            for (String table : tables) {
                if (!table.matches("[a-z0-9_]+")) throw new IllegalStateException("Unexpected table name");
                List<String> hashes = new ArrayList<>();
                try (var statement = connection.createStatement(); var rows = statement.executeQuery("SELECT * FROM \"" + table + "\"")) {
                    var meta = rows.getMetaData();
                    while (rows.next()) {
                        var digest = MessageDigest.getInstance("SHA-256");
                        for (int column=1; column<=meta.getColumnCount(); column++) {
                            field(digest, meta.getColumnLabel(column));
                            field(digest, rows.getString(column));
                        }
                        hashes.add(HexFormat.of().formatHex(digest.digest()));
                    }
                }
                Collections.sort(hashes);
                var digest = MessageDigest.getInstance("SHA-256");
                for (String hash : hashes) field(digest, hash);
                System.out.println(table + "\t" + hashes.size() + "\t" + HexFormat.of().formatHex(digest.digest()));
            }
        }
    }
}
