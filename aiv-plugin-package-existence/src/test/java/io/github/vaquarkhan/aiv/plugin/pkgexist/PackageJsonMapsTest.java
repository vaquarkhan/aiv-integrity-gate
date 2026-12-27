/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.pkgexist;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PackageJsonMapsTest {

    @Test
    void scriptNamesAreNotPackages() {
        String json = """
                {
                  "scripts": {
                    "watch-client": "echo hi"
                  },
                  "dependencies": {
                    "left-pad": "1.0.0"
                  }
                }
                """;
        List<DependencyDeclarations.Decl> decls = DependencyDeclarations.extract(
                "package.json", json, Set.of(), true);
        assertEquals(1, decls.size());
        assertEquals("left-pad", decls.get(0).name());
    }

    @Test
    void allFourDependencyMapsAreRead() {
        String json = """
                {
                  "dependencies": {
                    "a-pkg": "1"
                  },
                  "devDependencies": {
                    "b-pkg": "1"
                  },
                  "peerDependencies": {
                    "c-pkg": "1"
                  },
                  "optionalDependencies": {
                    "d-pkg": "1"
                  }
                }
                """;
        List<String> names = DependencyDeclarations.extract("package.json", json, Set.of(), true)
                .stream().map(DependencyDeclarations.Decl::name).toList();
        assertTrue(names.containsAll(List.of("a-pkg", "b-pkg", "c-pkg", "d-pkg")));
    }

    @Test
    void scopedUnknownPackageStillExtracts() {
        String json = """
                {
                  "dependencies": {
                    "@scope/ghost-ui": "1.0.0"
                  }
                }
                """;
        List<DependencyDeclarations.Decl> decls = DependencyDeclarations.extract(
                "package.json", json, Set.of(), true);
        assertEquals("@scope/ghost-ui", decls.get(0).name());
    }
}
