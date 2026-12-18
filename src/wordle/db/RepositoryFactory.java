package wordle.db;

import java.nio.file.Path;

/**
 * Factory selecting the database backend (default zero-dependency file store, or SQLite JDBC).
 */
public final class RepositoryFactory {
    private RepositoryFactory() {}

    public static WordleRepository create(String mode, Path dataDir) {
        if ("sqlite".equalsIgnoreCase(mode)) {
            Path dbPath = dataDir.resolve("wordle_arena.db");
            return new JdbcWordleRepository("jdbc:sqlite:" + dbPath.toAbsolutePath());
        }
        return new FileWordleRepository(dataDir);
    }
}
