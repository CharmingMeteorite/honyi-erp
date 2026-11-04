package com.haucheng.erp.importer;

/**
 * 导入被业务校验阻止。异常携带完整报告，命令行入口仍会落盘报告后再以非零码退出。
 */
public class TeachingAidImportException extends RuntimeException {
    private final TeachingAidImportReport report;

    public TeachingAidImportException(String message, TeachingAidImportReport report) {
        super(message);
        this.report = report;
    }

    public TeachingAidImportException(String message, TeachingAidImportReport report, Throwable cause) {
        super(message, cause);
        this.report = report;
    }

    public TeachingAidImportReport getReport() {
        return report;
    }
}
