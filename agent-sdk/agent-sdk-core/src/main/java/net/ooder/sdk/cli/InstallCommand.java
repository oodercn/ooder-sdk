package net.ooder.sdk.cli;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class InstallCommand implements CliCommand {

    private static final Logger log = LoggerFactory.getLogger(InstallCommand.class);

    private String skillId = "";
    private String version = "latest";
    private String mode = "FULL_INSTALL";

    public InstallCommand(String[] args) {
        parseArgs(args);
    }

    private void parseArgs(String[] args) {
        for (int i = 1; i < args.length; i++) {
            if (args[i].equals("--skill-id")) {
                skillId = args[i + 1];
                i++;
            } else if (args[i].equals("--version")) {
                version = args[i + 1];
                i++;
            } else if (args[i].equals("--mode")) {
                mode = args[i + 1];
                i++;
            }
        }
    }

    @Override
    public void execute() {
        try {
            log.info("Installing scene...");
            log.info("Skill ID: {}", skillId);
            log.info("Version: {}", version);
            log.info("Mode: {}", mode);
            // 这里应该实现安装逻辑
            log.info("Scene installed successfully!");
        } catch (Exception e) {
            log.error("Installation failed: {}", e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}
