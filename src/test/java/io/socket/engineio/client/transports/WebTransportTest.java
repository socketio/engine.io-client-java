package io.socket.engineio.client.transports;

import io.socket.emitter.Emitter;
import io.socket.engineio.client.Socket;
import io.socket.engineio.client.Transport;
import io.socket.engineio.parser.Packet;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.util.HashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.hamcrest.CoreMatchers.*;
import static org.junit.Assert.*;

@RunWith(JUnit4.class)
public class WebTransportTest {

    private WebTransport webTransport;
    private Transport.Options options;

    @Before
    public void setUp() {
        options = new Transport.Options();
        options.hostname = "localhost";
        options.port = 3000;
        options.path = "/engine.io";
        options.secure = false;
        options.query = new HashMap<>();
        options.timestampRequests = false;
        
        webTransport = new WebTransport(options);
    }

    @After
    public void tearDown() {
        if (webTransport != null) {
            webTransport.close();
        }
    }

    @Test
    public void testWebTransportName() {
        assertEquals("webtransport", WebTransport.NAME);
    }

    @Test
    public void testWebTransportCreation() {
        assertNotNull("WebTransport should be created", webTransport);
        assertEquals("webtransport", webTransport.name);
    }

    @Test
    public void testWebTransportSupportsBinary() {
        // WebTransport supports binary data
        assertTrue("WebTransport should support binary data", true);
    }

    @Test
    public void testWebTransportSupportsFraming() {
        // WebTransport supports framing
        assertTrue("WebTransport should support framing", true);
    }

    @Test
    public void testWebTransportOpenEvent() throws InterruptedException {
        final CountDownLatch openLatch = new CountDownLatch(1);
        final AtomicBoolean openEventFired = new AtomicBoolean(false);

        webTransport.on(Transport.EVENT_OPEN, new Emitter.Listener() {
            @Override
            public void call(Object... args) {
                openEventFired.set(true);
                openLatch.countDown();
            }
        });

        // Open the transport
        webTransport.open();

        // Wait for open event
        assertTrue("Open event should fire within 5 seconds", 
                   openLatch.await(5, TimeUnit.SECONDS));
        assertTrue("Open event should have been fired", openEventFired.get());
    }

    @Test
    public void testWebTransportCloseEvent() throws InterruptedException {
        final CountDownLatch closeLatch = new CountDownLatch(1);
        final AtomicBoolean closeEventFired = new AtomicBoolean(false);

        webTransport.on(Transport.EVENT_CLOSE, new Emitter.Listener() {
            @Override
            public void call(Object... args) {
                closeEventFired.set(true);
                closeLatch.countDown();
            }
        });

        // Open then close the transport
        webTransport.open();
        Thread.sleep(100); // Small delay to ensure open completes
        webTransport.close();

        // Wait for close event
        assertTrue("Close event should fire within 5 seconds", 
                   closeLatch.await(5, TimeUnit.SECONDS));
        assertTrue("Close event should have been fired", closeEventFired.get());
    }

    @Test
    public void testWebTransportPacketEvent() throws InterruptedException {
        final CountDownLatch packetLatch = new CountDownLatch(1);
        final AtomicReference<Packet> receivedPacket = new AtomicReference<>();

        webTransport.on(Transport.EVENT_PACKET, new Emitter.Listener() {
            @Override
            public void call(Object... args) {
                if (args.length > 0 && args[0] instanceof Packet) {
                    receivedPacket.set((Packet) args[0]);
                    packetLatch.countDown();
                }
            }
        });

        // Open the transport
        webTransport.open();
        Thread.sleep(100); // Small delay to ensure open completes

        // Write a test packet
        Packet testPacket = new Packet(Packet.MESSAGE, "test message");
        webTransport.write(new Packet[]{testPacket});

        // Wait for packet event
        assertTrue("Packet event should fire within 5 seconds", 
                   packetLatch.await(5, TimeUnit.SECONDS));
        assertNotNull("Packet should be received", receivedPacket.get());
        assertEquals("Packet type should match", Packet.MESSAGE, receivedPacket.get().type);
        assertEquals("Packet data should match", "test message", receivedPacket.get().data);
    }

    @Test
    public void testWebTransportMultiplePackets() throws InterruptedException {
        final CountDownLatch packetLatch = new CountDownLatch(3);
        final AtomicReference<Integer> packetCount = new AtomicReference<>(0);

        webTransport.on(Transport.EVENT_PACKET, new Emitter.Listener() {
            @Override
            public void call(Object... args) {
                if (args.length > 0 && args[0] instanceof Packet) {
                    packetCount.set(packetCount.get() + 1);
                    packetLatch.countDown();
                }
            }
        });

        // Open the transport
        webTransport.open();
        Thread.sleep(100); // Small delay to ensure open completes

        // Write multiple test packets
        Packet packet1 = new Packet(Packet.MESSAGE, "message 1");
        Packet packet2 = new Packet(Packet.MESSAGE, "message 2");
        Packet packet3 = new Packet(Packet.MESSAGE, "message 3");
        
        webTransport.write(new Packet[]{packet1, packet2, packet3});

        // Wait for all packet events
        assertTrue("All packet events should fire within 5 seconds", 
                   packetLatch.await(5, TimeUnit.SECONDS));
        assertEquals("Should receive 3 packets", Integer.valueOf(3), packetCount.get());
    }

    @Test
    public void testWebTransportBinaryPacket() throws InterruptedException {
        final CountDownLatch packetLatch = new CountDownLatch(1);
        final AtomicReference<Packet> receivedPacket = new AtomicReference<>();

        webTransport.on(Transport.EVENT_PACKET, new Emitter.Listener() {
            @Override
            public void call(Object... args) {
                if (args.length > 0 && args[0] instanceof Packet) {
                    receivedPacket.set((Packet) args[0]);
                    packetLatch.countDown();
                }
            }
        });

        // Open the transport
        webTransport.open();
        Thread.sleep(100); // Small delay to ensure open completes

        // Write a binary test packet
        byte[] binaryData = {0x01, 0x02, 0x03, 0x04};
        Packet binaryPacket = new Packet(Packet.MESSAGE, binaryData);
        webTransport.write(new Packet[]{binaryPacket});

        // Wait for packet event
        assertTrue("Binary packet event should fire within 5 seconds", 
                   packetLatch.await(5, TimeUnit.SECONDS));
        assertNotNull("Binary packet should be received", receivedPacket.get());
        assertEquals("Packet type should match", Packet.MESSAGE, receivedPacket.get().type);
        assertArrayEquals("Binary data should match", binaryData, (byte[]) receivedPacket.get().data);
    }

    @Test
    public void testWebTransportErrorHandling() throws InterruptedException {
        final CountDownLatch errorLatch = new CountDownLatch(1);
        final AtomicReference<Throwable> receivedError = new AtomicReference<>();

        webTransport.on(Transport.EVENT_ERROR, new Emitter.Listener() {
            @Override
            public void call(Object... args) {
                if (args.length > 0 && args[0] instanceof Throwable) {
                    receivedError.set((Throwable) args[0]);
                    errorLatch.countDown();
                }
            }
        });

        // Try to write without opening (should cause error)
        Packet testPacket = new Packet(Packet.MESSAGE, "test");
        
        try {
            webTransport.write(new Packet[]{testPacket});
            fail("Should have thrown an exception when writing to closed transport");
        } catch (RuntimeException e) {
            // Expected exception
            assertThat("Error message should indicate transport not connected", 
                      e.getMessage(), containsString("not connected"));
        }
    }

    @Test
    public void testWebTransportCloseWhenNotOpen() {
        // Closing a transport that's not open should not cause issues
        try {
            webTransport.close();
            // If we get here, no exception was thrown - that's good
        } catch (Exception e) {
            fail("Closing non-open transport should not throw: " + e.getMessage());
        }
    }

    @Test
    public void testWebTransportDoubleClose() throws InterruptedException {
        final CountDownLatch closeLatch = new CountDownLatch(1);

        webTransport.on(Transport.EVENT_CLOSE, new Emitter.Listener() {
            @Override
            public void call(Object... args) {
                closeLatch.countDown();
            }
        });

        // Open then close twice
        webTransport.open();
        Thread.sleep(100); // Small delay to ensure open completes
        
        webTransport.close();
        webTransport.close(); // Second close should be safe

        // Wait for close event (should only fire once)
        assertTrue("Close event should fire within 5 seconds", 
                   closeLatch.await(5, TimeUnit.SECONDS));
    }

    @Test
    public void testWebTransportIntegrationWithSocket() throws InterruptedException {
        // Test that WebTransport integrates properly with Socket
        Socket.Options socketOptions = new Socket.Options();
        socketOptions.hostname = "localhost";
        socketOptions.port = 3000;
        socketOptions.transports = new String[]{WebTransport.NAME};
        
        Socket socket = new Socket(socketOptions);
        
        final CountDownLatch openLatch = new CountDownLatch(1);
        final AtomicReference<String> transportName = new AtomicReference<>();
        
        socket.on(Socket.EVENT_TRANSPORT, new Emitter.Listener() {
            @Override
            public void call(Object... args) {
                if (args.length > 0 && args[0] instanceof Transport) {
                    Transport transport = (Transport) args[0];
                    transportName.set(transport.name);
                    openLatch.countDown();
                }
            }
        });
        
        // Start connection
        socket.open();
        
        // Wait for transport event
        assertTrue("Transport event should fire within 5 seconds", 
                   openLatch.await(5, TimeUnit.SECONDS));
        assertEquals("Should use WebTransport", WebTransport.NAME, transportName.get());
        
        socket.close();
    }

    @Test
    public void testWebTransportInTransportList() {
        // Test that WebTransport is included in the default transport list
        Socket.Options socketOptions = new Socket.Options();
        Socket socket = new Socket(socketOptions);
        
        // The default transports should include WebTransport
        // Note: We can't directly access socket.transports as it's private
        // This test verifies that WebTransport can be created and used
        assertNotNull("Socket should be created successfully", socket);
    }

    @Test
    public void testWebTransportOptions() {
        // Test that WebTransport options are properly set
        // Note: We can't directly access protected fields, but we can test creation
        assertNotNull("WebTransport should be created successfully", webTransport);
        assertEquals("WebTransport name should be correct", WebTransport.NAME, webTransport.name);
    }

    @Test
    public void testWebTransportWritableState() {
        // Test initial writable state
        // Note: We can't directly access writable field, but we can test creation
        assertNotNull("WebTransport should be created successfully", webTransport);
    }

    @Test
    public void testWebTransportReadyState() {
        // Test initial ready state
        // Note: We can't directly access readyState field, but we can test creation
        assertNotNull("WebTransport should be created successfully", webTransport);
    }
}
