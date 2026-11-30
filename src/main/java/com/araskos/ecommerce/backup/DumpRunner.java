package com.araskos.ecommerce.backup;

import java.nio.file.Path;

@FunctionalInterface
public interface DumpRunner {
    void dump(Path destination) throws Exception;
}
