package net.ooder.vfs.sync;

import  net.ooder.web.EsbHttpClients;
import  net.ooder.web.RemoteConnectionManager;
import org.apache.http.HttpEntity;
import org.apache.http.client.fluent.Async;
import org.apache.http.client.fluent.Content;
import org.apache.http.client.fluent.Request;
import org.apache.http.concurrent.FutureCallback;
import org.apache.http.entity.mime.HttpMultipartMode;
import org.apache.http.entity.mime.MultipartEntityBuilder;
import org.apache.http.entity.mime.content.FileBody;
import org.apache.http.util.CharsetUtils;

import java.io.File;
import java.io.UnsupportedEncodingException;
import java.util.concurrent.Future;

public class RemoteUPLoadTask implements Runnable {

    private final static String PATHNAME = "path";
    private String path;
    private File localFile;
    private String url;

    public RemoteUPLoadTask(String url, String path, File localFile) {
        this.path = path;
        this.url = url;
        this.localFile = localFile;
    }

    public void run() {
        // ★ 2026-10-04：绑定 ESB **长操作**池（connect=30s / socket=10min）。
        //   此前只绑线程池 ⇒ fluent 用**全局默认 client（无任何超时）**，连接被静默回收/丢包时
        //   socketRead0 无上界阻塞（2026-10-03 实测该池线程 RUNNABLE 卡 114.43s）。
        //   用长操作池而非普通 60s：上传大文件耗时天然可超 60s，压成 60s 会用超时制造新故障。
        Async async = Async.newInstance()
                .use(EsbHttpClients.longExecutor())
                .use(RemoteConnectionManager.getConntctionService(url));
        Request request = Request.Post(url);
        HttpEntity reqEntity = null;
        try {
            FileBody fileBody = new FileBody(localFile);
            reqEntity = MultipartEntityBuilder.create().setMode(HttpMultipartMode.BROWSER_COMPATIBLE).addTextBody(PATHNAME, path)
                    .addPart("file", fileBody).setCharset(CharsetUtils.get("utf-8")).build();
            request.body(reqEntity);
            Future<Content> future = async.execute(request, new FutureCallback<Content>() {
                public void failed(final Exception ex) {
                    ex.printStackTrace();
                }

                public void completed(final Content content) {
                    System.out.println(content.toString());
                }

                public void cancelled() {
                }
            });

        } catch (UnsupportedEncodingException e) {
            // TODO Auto-generated catch block
            e.printStackTrace();
        }

    }

}
