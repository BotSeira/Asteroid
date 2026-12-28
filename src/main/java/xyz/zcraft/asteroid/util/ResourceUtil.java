package xyz.zcraft.asteroid.util;

import java.io.IOException;
import java.io.InputStream;

public class ResourceUtil {
    public static InputStream getResourceAsStream(String name) throws IOException {
        return ResourceUtil.class.getResourceAsStream(name);
    }

    public static byte[] getResourceAsBytes(String name) throws IOException {
        try (InputStream is = getResourceAsStream(name)) {
            if (is == null) {
                throw new java.io.FileNotFoundException("Resource not found: " + name);
            }
            return is.readAllBytes();
        }
    }
}
