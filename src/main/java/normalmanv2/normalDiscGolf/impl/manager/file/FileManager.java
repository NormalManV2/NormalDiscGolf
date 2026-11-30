package normalmanv2.normalDiscGolf.impl.manager.file;

import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormats;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardReader;
import normalmanv2.normalDiscGolf.NormalDiscGolfPlugin;
import org.bukkit.Bukkit;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.logging.Level;

public class FileManager {

    private final Path obstacleFolder;

    public FileManager(NormalDiscGolfPlugin plugin) {
        this.obstacleFolder = plugin.getDataFolder().toPath().resolve("obstacles");
        try {
            Files.createDirectories(this.obstacleFolder);
        } catch (IOException exception) {
            plugin.getLogger().log(Level.WARNING, "Could not create optional obstacle folder " + this.obstacleFolder, exception);
        }
    }

    /**
     * Get an obstacle schematic file by its name.
     *
     * @param fileName The name of the schematic file (without extension).
     * @return An Optional containing the Path if it exists, or an empty Optional if not found.
     */
    public Optional<Path> getObstacle(String fileName) {
        Path schematicPath = this.obstacleFolder.resolve(fileName + ".schem");
        if (this.isUsableSchematic(schematicPath)) {
            return Optional.of(schematicPath);
        }
        return Optional.empty();
    }

    /**
     * Get the directory where obstacle schematics are stored.
     *
     * @return The obstacle folder as a Path.
     */
    public Path getObstacleFolder() {
        return this.obstacleFolder;
    }

    /**
     * List all schematic files in the obstacle folder.
     *
     * @return A Stream of Path objects representing all schematic files.
     * @throws IOException If an I/O error occurs while reading the directory.
     */
    public DirectoryStream<Path> listObstacles() throws IOException {
        return Files.newDirectoryStream(this.obstacleFolder, "*.schem");
    }

    /**
     * Delete a specific schematic file by its name.
     *
     * @param fileName The name of the schematic file to delete.
     * @return true if the file was successfully deleted, false otherwise.
     */
    public boolean deleteObstacle(String fileName) {
        Path schematicPath = this.obstacleFolder.resolve(fileName + ".schem");
        try {
            return Files.deleteIfExists(schematicPath);
        } catch (IOException e) {
            e.printStackTrace();
            return false;
        }
    }

    private boolean isUsableSchematic(Path schematicPath) {
        if (!Files.exists(schematicPath) || !Files.isRegularFile(schematicPath)) {
            return false;
        }

        try {
            if (Files.size(schematicPath) <= 0) {
                return false;
            }
            if (!Bukkit.getPluginManager().isPluginEnabled("WorldEdit")) return true;

            ClipboardFormat format = ClipboardFormats.findByFile(schematicPath.toFile());
            if (format == null) {
                return false;
            }

            try (ClipboardReader reader = format.getReader(Files.newInputStream(schematicPath))) {
                reader.read();
                return true;
            }
        } catch (IOException exception) {
            return false;
        }
    }
}
