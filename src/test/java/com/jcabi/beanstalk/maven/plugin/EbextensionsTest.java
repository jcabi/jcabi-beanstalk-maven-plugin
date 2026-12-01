/*
 * SPDX-FileCopyrightText: Copyright (c) 2012-2025 Yegor Bugayenko
 * SPDX-License-Identifier: MIT
 */
package com.jcabi.beanstalk.maven.plugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Test case for {@link Ebextensions}.
 *
 * @since 0.14
 */
final class EbextensionsTest {

    @Test
    void ignoresNonConfigFilesAlongsideValidConfig(@TempDir final Path temp)
        throws Exception {
        Assertions.assertDoesNotThrow(
            () -> new Ebextensions(EbextensionsTest.war(temp)).validate(),
            "a non-config backup file must not be parsed as configuration"
        );
    }

    private static File war(final Path temp) throws IOException {
        final Path war = temp.resolve("test.war");
        try (
            ZipOutputStream out = new ZipOutputStream(
                Files.newOutputStream(war)
            )
        ) {
            out.putNextEntry(new ZipEntry(".ebextensions/"));
            out.putNextEntry(new ZipEntry(".ebextensions/01.config"));
            out.write("option_settings: {}".getBytes(StandardCharsets.UTF_8));
            out.putNextEntry(new ZipEntry(".ebextensions/01.config.bak"));
            out.write("key: [unclosed".getBytes(StandardCharsets.UTF_8));
        }
        return war.toFile();
    }
}
