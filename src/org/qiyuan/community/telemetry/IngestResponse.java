package org.qiyuan.community.telemetry;

final class IngestResponse {
    private IngestResponse(){}
    static boolean confirmsDurableStorage(int statusCode){return statusCode==204;}
}
