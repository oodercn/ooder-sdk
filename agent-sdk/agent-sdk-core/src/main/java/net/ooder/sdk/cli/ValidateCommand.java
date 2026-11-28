package net.ooder.sdk.cli;

import net.ooder.sdk.validator.SceneValidator;
import net.ooder.sdk.validator.impl.SceneValidatorImpl;
import net.ooder.sdk.validator.ScenePackage;
import net.ooder.sdk.validator.ValidationResult;
import net.ooder.sdk.validator.ValidationReportGenerator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ValidateCommand implements CliCommand {

    private static final Logger log = LoggerFactory.getLogger(ValidateCommand.class);
    
    private int level = 4;
    private String path = ".";
    private String format = "yaml";
    
    public ValidateCommand(String[] args) {
        parseArgs(args);
    }
    
    private void parseArgs(String[] args) {
        for (int i = 1; i < args.length; i++) {
            if (args[i].equals("--level")) {
                level = Integer.parseInt(args[i + 1]);
                i++;
            } else if (args[i].equals("--path")) {
                path = args[i + 1];
                i++;
            } else if (args[i].equals("--format")) {
                format = args[i + 1];
                i++;
            }
        }
    }
    
    @Override
    public void execute() {
        try {
            ScenePackage scene = ScenePackage.load(path);
            SceneValidator validator = new SceneValidatorImpl();
            
            ValidationResult result = validator.validateLevel(scene, level);
            
            // 这里应该实现报告生成逻辑
            log.info("Validation Result:");
            log.info("=================");
            log.info("Valid: {}", result.isValid());
            log.info("Total Checks: {}", result.getTotalChecks());
            log.info("Passed: {}", result.getPassed());
            log.info("Warnings: {}", result.getWarnings());
            log.info("Errors: {}", result.getErrors());
            log.info("Score: {}", result.getScore());
            
            if (!result.isValid()) {
                System.exit(1);
            }
        } catch (Exception e) {
            log.error("Validation failed: {}", e.getMessage());
            e.printStackTrace();
            System.exit(1);
        }
    }
}
