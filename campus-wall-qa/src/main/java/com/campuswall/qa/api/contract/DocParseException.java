package com.campuswall.qa.api.contract;

/**
 * 文档解析异常：文件损坏、格式不支持或服务器缺少解析工具时抛出。
 *
 * <p>属于可预期的用户侧错误，HTTP 层按 400 返回可读原因，不视为服务端故障。</p>
 */
public class DocParseException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * 指定原因构造。
     *
     * @param message 可读的失败原因
     */
    public DocParseException(String message) {
        super(message);
    }
}
