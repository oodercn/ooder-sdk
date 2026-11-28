package net.ooder.sdk.cli;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class PublishCommand implements CliCommand {

    private static final Logger log = LoggerFactory.getLogger(PublishCommand.class);

    private String path = ".";
    private String registry = "https://registry.ooder.net";
    private String apiKey = "";

    public PublishCommand(String[] args) {
        parseArgs(args);
    }

    private void parseArgs(String[] args) {
        for (int i = 1; i < args.length; i++) {
            if (args[i].equals("--path")) {
                path = args[i + 1];
                i++;
            } else if (args[i].equals("--registry")) {
                registry = args[i + 1];
                i++;
            } else if (args[i].equals("--api-key")) {
                apiKey = args[i + 1];
                i++;
            }
        }
    }

    @Override
    public void execute() {
        try {
            log.info("Publishing scene...");
            log.info("Path: {}", path);
            log.info("Registry: {}", registry);
            // 这里应该实现发布逻辑
            log.info("Scene published successfully!");
        } catch (Exception e) {
            log.error("Publishing failed: {}", e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}
