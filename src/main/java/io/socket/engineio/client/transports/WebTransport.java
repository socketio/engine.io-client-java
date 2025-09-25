package io.socket.engineio.client.transports;

import io.socket.engineio.client.Transport;
import io.socket.engineio.parser.Packet;
import io.socket.parseqs.ParseQS;
import io.socket.thread.EventThread;
import io.socket.yeast.Yeast;
import org.eclipse.jetty.http3.client.HTTP3Client;
import org.eclipse.jetty.http3.api.Session;
import org.eclipse.jetty.http3.api.Stream;
import org.eclipse.jetty.http3.frames.DataFrame;
import org.eclipse.jetty.http3.frames.HeadersFrame;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.HttpURI;
import org.eclipse.jetty.http.HttpVersion;
import org.eclipse.jetty.http.MetaData;
import org.eclipse.jetty.quic.client.ClientQuicConfiguration;
import org.eclipse.jetty.quic.quiche.client.QuicheTransport;
import org.eclipse.jetty.quic.quiche.client.QuicheClientQuicConfiguration;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.eclipse.jetty.util.Promise;

import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

/**
 * WebTransport implementation for Engine.IO client.
 * 
 * This transport uses HTTP/3 and QUIC to provide WebTransport functionality,
 * offering improved performance over traditional HTTP long-polling and WebSockets.
 * 
 * The implementation uses Eclipse Jetty's HTTP/3 client to establish connections
 * and manage data streams over the QUIC protocol.
 */
public class WebTransport extends Transport {

    public static final String NAME = "webtransport";

    private static final Logger logger = Logger.getLogger(WebTransport.class.getName());

    // HTTP/3 client components
    private HTTP3Client http3Client;
    private Session.Client session;
    private Stream.Client webTransportStream;
    private SslContextFactory.Client sslContextFactory;
    
    // Connection state
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private boolean streamCreated = false;

    public WebTransport(Options opts) {
        super(opts);
        this.name = NAME;
    }

    /**
     * Build the connection URI for WebTransport
     */
    protected String uri() {
        Map<String, String> query = this.query;
        if (query == null) {
            query = new HashMap<String, String>();
        }
        
        // WebTransport requires HTTPS
        String schema = "https";
        String port = "";

        if (this.timestampRequests) {
            query.put(this.timestampParam, Yeast.yeast());
        }

        // Add transport parameter
        query.put("transport", NAME);

        String derivedQuery = ParseQS.encode(query);

        if (this.port > 0 && this.port != 443) {
            port = ":" + this.port;
        }

        if (derivedQuery.length() > 0) {
            derivedQuery = "?" + derivedQuery;
        }

        boolean ipv6 = this.hostname.contains(":");
        return schema + "://" + (ipv6 ? "[" + this.hostname + "]" : this.hostname) + port + this.path + derivedQuery;
    }

    @Override
    protected void doOpen() {
        
        try {
            // Step 1: Initialize HTTP/3 client and configuration
            initializeHttp3Client();
            
            // Step 2: Create HTTP/3 session and establish connection
            createHttp3Session();
            
            
        } catch (Exception e) {
            logger.severe("WebTransport: Connection failed - " + e.getMessage());
            EventThread.exec(() -> emit("error", e));
        }
    }

    /**
     * Step 1: Initialize HTTP/3 client and QUIC configuration
     */
    private void initializeHttp3Client() throws Exception {
        
        // Configure SSL context for secure connections
        sslContextFactory = new SslContextFactory.Client();
        sslContextFactory.setTrustAll(true); // For testing with self-signed certificates
        sslContextFactory.setEndpointIdentificationAlgorithm(null); // Disable hostname verification for testing
        
        // Start the SSL context factory
        sslContextFactory.start();
        
        // Create a QUIC configuration suitable for HTTP/3 using Quiche
        QuicheClientQuicConfiguration quicheConfig = new QuicheClientQuicConfiguration();
        
        // Configure the QUIC configuration with our SSL context factory
        try {
            quicheConfig.configure(sslContextFactory);
        } catch (Exception e) {
            throw new RuntimeException("Failed to configure QUIC with SSL context", e);
        }
        
        ClientQuicConfiguration clientQuicConfig = quicheConfig;
        
        // Instantiate HTTP3Client
        http3Client = new HTTP3Client(clientQuicConfig);
        
        // Configure HTTP/3 features
        http3Client.getHTTP3Configuration().setStreamIdleTimeout(15000);
        
        // Note: ALPN configuration is handled internally by QuicheClientQuicConfiguration
        
        // Start HTTP3Client
        http3Client.start();
        
    }

    /**
     * Step 2: Create HTTP/3 session and establish connection
     */
    private void createHttp3Session() throws Exception {
        
        // Parse the URI to get host and port
        URI connectionUri = URI.create(uri());
        String host = connectionUri.getHost();
        int port = connectionUri.getPort();
        if (port == -1) {
            port = connectionUri.getScheme().equals("https") ? 443 : 80;
        }
        
        // Server address and port
        SocketAddress serverAddress = new InetSocketAddress(host, port);
        
        
        try {
            
            // Connect to the server using the correct Jetty API
            final java.util.concurrent.CountDownLatch sessionLatch = new java.util.concurrent.CountDownLatch(1);
            final java.util.concurrent.atomic.AtomicReference<Session.Client> sessionRef = new java.util.concurrent.atomic.AtomicReference<>();
            final java.util.concurrent.atomic.AtomicReference<Throwable> sessionError = new java.util.concurrent.atomic.AtomicReference<>();
            
            // Create QuicheTransport as specified in the official Jetty documentation
            QuicheClientQuicConfiguration quicheConfig = new QuicheClientQuicConfiguration();
            QuicheTransport quicheTransport = new QuicheTransport(quicheConfig);
            
            // Use the correct connect method signature: connect(Transport, SocketAddress, Session.Client.Listener, Promise)
            
            http3Client.connect(quicheTransport, serverAddress, new Session.Client.Listener() {
                // Session listener methods - can be empty for basic usage
            }, new Promise.Invocable<Session.Client>() {
                        @Override
                public void succeeded(Session.Client result) {
                    sessionRef.set(result);
                    sessionLatch.countDown();
                }
                
                @Override
                public void failed(Throwable x) {
                    logger.severe("WebTransport: ❌ HTTP/3 connection promise failed - " + x.getClass().getSimpleName() + ": " + x.getMessage());
                    if (x.getCause() != null) {
                        logger.severe("WebTransport: Promise failure root cause - " + x.getCause().getClass().getSimpleName() + ": " + x.getCause().getMessage());
                    }
                    x.printStackTrace();
                    sessionError.set(x);
                    sessionLatch.countDown();
                }
                
                public boolean isInvocable() {
                    return false;
                }
            });
            
            
            // Wait for connection to complete
            if (!sessionLatch.await(2, TimeUnit.SECONDS)) {
                throw new RuntimeException("HTTP/3 connection timeout");
            }
            
            if (sessionError.get() != null) {
                throw new RuntimeException("HTTP/3 connection failed", sessionError.get());
            }
            
            session = sessionRef.get();
            
            // Create WebTransport session
            createWebTransportSession();
            
        } catch (Exception e) {
            logger.severe("WebTransport: HTTP/3 connection failed - " + e.getMessage());
            handleConnectionError(e);
            throw e;
        }
    }

    /**
     * Step 3: Create WebTransport session using extended CONNECT
     */
    private void createWebTransportSession() throws Exception {
        
        if (session == null) {
            throw new RuntimeException("No HTTP/3 session available for WebTransport session creation");
        }
        
        try {
            // Parse the URI to get host and port
            URI connectionUri = URI.create(uri());
            String host = connectionUri.getHost();
            int port = connectionUri.getPort();
            if (port == -1) {
                port = connectionUri.getScheme().equals("https") ? 443 : 80;
            }
            
            // Prepare the CONNECT request headers for WebTransport
            HttpFields requestHeaders = HttpFields.build()
                .put(":method", "CONNECT")
                .put(":authority", host + ":" + port)
                .put(":path", connectionUri.getPath() + "?" + connectionUri.getQuery()) // Include query parameters
                .put(":protocol", "webtransport"); // WebTransport protocol (not WebSocket!)
            
            // Create the request metadata
            MetaData.Request request = new MetaData.Request("CONNECT", 
                HttpURI.from("https://" + host + ":" + port + connectionUri.getPath()), 
                HttpVersion.HTTP_3, requestHeaders);
            
            // Create the HEADERS frame
            HeadersFrame headersFrame = new HeadersFrame(request, true);
            
            // Send the CONNECT request using the correct Jetty API
            final java.util.concurrent.CountDownLatch streamLatch = new java.util.concurrent.CountDownLatch(1);
            final java.util.concurrent.atomic.AtomicReference<Stream.Client> streamRef = new java.util.concurrent.atomic.AtomicReference<>();
            final java.util.concurrent.atomic.AtomicReference<Throwable> streamError = new java.util.concurrent.atomic.AtomicReference<>();
            
            session.newRequest(headersFrame, new Stream.Client.Listener() {
                    public void onHeaders(Stream.Client stream, HeadersFrame frame) {
                        // Handle the response
                        MetaData.Response response = (MetaData.Response) frame.getMetaData();
                        
                        if (response.getStatus() == 200) {
                            // WebTransport session established
                            streamCreated = true;
                            connected.set(true);
                            streamRef.set(stream);
                            streamLatch.countDown();
                            EventThread.exec(() -> onOpen());
                        } else {
                            // Handle error
                            logger.severe("WebTransport: WebTransport session failed with status: " + response.getStatus());
                            RuntimeException error = new RuntimeException("WebTransport session failed with status: " + response.getStatus());
                            streamError.set(error);
                            streamLatch.countDown();
                            handleConnectionError(error);
                        }
                    }
                    
                    public void onData(Stream.Client stream, DataFrame frame, org.eclipse.jetty.util.Callback callback) {
                        // Handle incoming data
                        ByteBuffer buffer = frame.getByteBuffer();
                        byte[] bytes = new byte[buffer.remaining()];
                        buffer.get(bytes);
                        String content = new String(bytes, StandardCharsets.UTF_8);
                        
                        // Handle incoming data
                        handleIncomingData(content);
                        
                        // Acknowledge the data
                        callback.succeeded();
                    }
                    
                    public void onFailure(Stream.Client stream, long error, Throwable failure) {
                        logger.warning("WebTransport: Stream failure - " + failure.getMessage());
                        streamError.set(failure);
                        streamLatch.countDown();
                        handleConnectionError(failure);
                    }
                }, new Promise.Invocable<Stream>() {
                    @Override
                    public void succeeded(Stream result) {
                        // Stream creation succeeded - actual response handling is in onHeaders
                    }
                    
                    @Override
                    public void failed(Throwable x) {
                        streamError.set(x);
                        streamLatch.countDown();
                    }
                    
                    public boolean isInvocable() {
                        return false;
                    }
                });
            
            // Wait for stream creation to complete
            if (!streamLatch.await(2, TimeUnit.SECONDS)) {
                throw new RuntimeException("WebTransport stream creation timeout");
            }
            
            if (streamError.get() != null) {
                throw new RuntimeException("WebTransport stream creation failed", streamError.get());
            }
            
            webTransportStream = streamRef.get();
            
            
        } catch (Exception e) {
            logger.severe("WebTransport: WebTransport session creation failed - " + e.getMessage());
            handleConnectionError(e);
            throw e;
        }
    }

    /**
     * Handle incoming data from the WebTransport stream
     */
    private void handleIncomingData(String dataString) {
        
        try {
            // Parse the incoming data as Engine.IO packets
            io.socket.engineio.parser.Parser.decodePayload(dataString, new io.socket.engineio.parser.Parser.DecodePayloadCallback() {
                @Override
                public boolean call(Packet packet, int index, int total) {
                    EventThread.exec(() -> onPacket(packet));
                    return true;
                }
            });
        } catch (Exception e) {
            logger.warning("WebTransport: Error processing incoming data - " + e.getMessage());
        }
    }

    /**
     * Handle connection errors
     */
    private void handleConnectionError(Throwable error) {
        logger.severe("WebTransport: Connection error - " + error.getMessage());
        connected.set(false);
        EventThread.exec(() -> emit("error", error));
    }

    @Override
    protected void doClose() {
        
        try {
            // Close WebTransport stream
            if (webTransportStream != null) {
                // Send close frame
                ByteBuffer closeBuffer = ByteBuffer.allocate(0);
                webTransportStream.data(new DataFrame(closeBuffer, true), new Promise.Invocable<Stream>() {
                    @Override
                    public void succeeded(Stream result) {
                        // Close frame sent successfully
                    }
                    
                    @Override
                    public void failed(Throwable x) {
                        logger.warning("WebTransport: Failed to send close frame - " + x.getMessage());
                    }
                    
                    public boolean isInvocable() {
                        return false;
                    }
                });
                webTransportStream = null;
            }

            // Close HTTP/3 session
            if (session != null) {
                // Session cleanup is handled by the HTTP/3 client
                session = null;
            }
            
            // Stop HTTP/3 client
            if (http3Client != null) {
                http3Client.stop();
            }
            
            // Stop SSL context factory
            if (sslContextFactory != null) {
                sslContextFactory.stop();
            }
        } catch (Exception e) {
            logger.warning("WebTransport: Error stopping HTTP/3 resources - " + e.getMessage());
        }
        
        connected.set(false);
        onClose();
    }

    @Override
    protected void write(Packet[] packets) {
        if (!connected.get()) {
            throw new RuntimeException("WebTransport not connected");
        }

        if (!streamCreated) {
            throw new RuntimeException("WebTransport stream not created");
        }

        // Send packets through WebTransport stream
        sendPacketsThroughStream(packets);
    }
    
    /**
     * Send packets through the WebTransport stream
     */
    private void sendPacketsThroughStream(Packet[] packets) {
        
        try {
            // Serialize packets for HTTP/3 transmission
            String serializedData = serializePackets(packets);
            
            // Convert to bytes for transmission
            byte[] dataBytes = serializedData.getBytes(StandardCharsets.UTF_8);
            
            // Send data through the HTTP/3 stream
            if (webTransportStream != null && streamCreated) {
                
                // Create data frame
                ByteBuffer buffer = ByteBuffer.wrap(dataBytes);
                DataFrame dataFrame = new DataFrame(buffer, false);
                
                // Send the data using the correct Jetty API
                webTransportStream.data(dataFrame, new Promise.Invocable<Stream>() {
                    @Override
                    public void succeeded(Stream result) {
                        // Data sent successfully
                    }
                    
                @Override
                    public void failed(Throwable x) {
                        logger.warning("WebTransport: Failed to send data - " + x.getMessage());
                    }
                    
                    public boolean isInvocable() {
                        return false;
                    }
                });
                
            } else {
                logger.warning("WebTransport: No stream available, cannot send data");
                throw new RuntimeException("WebTransport stream not available");
            }
            
            
        } catch (Exception e) {
            logger.severe("WebTransport: Error sending packets - " + e.getMessage());
            handleConnectionError(e);
        }
    }

    /**
     * Serialize packets for transmission
     */
    private String serializePackets(Packet[] packets) {
        StringBuilder payload = new StringBuilder();
        
        for (Packet packet : packets) {
            try {
                // Encode each packet
                io.socket.engineio.parser.Parser.encodePacket(packet, new io.socket.engineio.parser.Parser.EncodeCallback() {
                    @Override
                    public void call(Object data) {
                        if (payload.length() > 0) {
                            payload.append("\u001e"); // ASCII Record Separator
                        }
                        payload.append(data.toString());
                    }
                });
            } catch (Exception e) {
                logger.warning("WebTransport: Error encoding packet - " + e.getMessage());
            }
        }
        
        return payload.toString();
    }
}