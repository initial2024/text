package okhttp3;
import java.util.concurrent.*;

/** No transport. Only hand callbacks to the isolated test process. */
public final class OkHttpClient {
    public static final BlockingQueue<Socket> opened=new LinkedBlockingQueue<>();
    public static final class Builder {
        public Builder connectTimeout(long n,TimeUnit u){return this;}
        public Builder readTimeout(long n,TimeUnit u){return this;}
        public Builder writeTimeout(long n,TimeUnit u){return this;}
        public Builder pingInterval(long n,TimeUnit u){return this;}
        public Builder retryOnConnectionFailure(boolean allow){if(allow)throw new AssertionError();return this;}
        public Builder followRedirects(boolean allow){if(allow)throw new AssertionError();return this;}
        public Builder followSslRedirects(boolean allow){if(allow)throw new AssertionError();return this;}
        public OkHttpClient build(){return new OkHttpClient();}
    }
    public static final class Socket implements WebSocket {
        public final WebSocketListener listener;
        public final BlockingQueue<String> frames=new LinkedBlockingQueue<>();
        Socket(WebSocketListener listener){this.listener=listener;}
        public Request request(){throw new AssertionError();}
        public long queueSize(){return 0;}
        public boolean send(String msg){return frames.offer(msg);}
        public boolean send(okio.ByteString bytes){throw new AssertionError();}
        public boolean close(int code,String reason){return true;}
        public void cancel(){}
    }
    public WebSocket newWebSocket(Request request,WebSocketListener listener){
        Socket socket=new Socket(listener);
        opened.add(socket);
        return socket;
    }
    public OkHttpClient dispatcher(){return this;}
    public void cancelAll(){}
}
