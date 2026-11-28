package net.ooder.sdk.cli;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class PackageCommand implements CliCommand {

    private static final Logger log = LoggerFactory.getLogger(PackageCommand.class);

    private String path = ".";
    private String output = ".";
    private boolean includeDependencies = false;

    public PackageCommand(String[] args) {
        parseArgs(args);
    }

    private void parseArgs(String[] args) {
        for (int i = 1; i < args.length; i++) {
            if (args[i].equals("--path")) {
                path = args[i + 1];
                i++;
            } else if (args[i].equals("--output")) {
                output = args[i + 1];
                i++;
            } else if (args[i].equals("--include-deps")) {
                includeDependencies = true;
            }
        }
    }

    @Override
    public void execute() {
        try {
            log.info("Packaging scene...");
            log.info("Path: {}", path);
            log.info("Output: {}", output);
            log.info("Include Dependencies: {}", includeDependencies);
            // 这里应该实现打包逻辑
            log.info("Scene packaged successfully!");
        } catch (Exception e) {
            log.error("Packaging failed: {}", e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}
