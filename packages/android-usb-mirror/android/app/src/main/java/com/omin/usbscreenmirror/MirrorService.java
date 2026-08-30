package com.omin.usbscreenmirror;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.IBinder;
import android.os.Parcelable;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.view.Surface;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

public final class MirrorService extends Service {
    public static final String ACTION_START = "com.omin.usbscreenmirror.action.START";
    public static final String ACTION_STOP = "com.omin.usbscreenmirror.action.STOP";
    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_PROJECTION_DATA = "projection_data";
    public static final String EXTRA_PROFILE = "profile";

    private static final int NOTIFICATION_ID = 27183;
    private static final String CHANNEL_ID = "usb_mirror";
    private static final int PORT = 27183;
    private static final byte[] MAGIC = new byte[]{'O', 'M', 'N', '1'};

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    private final AtomicBoolean stopping = new AtomicBoolean(false);
    private MediaProjection projection;
    private VirtualDisplay virtualDisplay;
    private MediaCodec encoder;
    private Surface inputSurface;
    private ServerSocket serverSocket;
    private Thread streamThread;
    private byte[] codecConfig;

    public static boolean isRunning() {
        return RUNNING.get();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopCapture();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(action) || RUNNING.get()) {
            return START_NOT_STICKY;
        }

        startForegroundNotification();
        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
        Intent projectionData = getParcelableIntent(intent, EXTRA_PROJECTION_DATA);
        int profile = intent.getIntExtra(EXTRA_PROFILE, 0);

        if (projectionData == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        try {
            startCapture(resultCode, projectionData, profile);
        } catch (Exception error) {
            stopCapture();
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @SuppressWarnings("deprecation")
    private Intent getParcelableIntent(Intent source, String key) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return source.getParcelableExtra(key, Intent.class);
        }
        Parcelable parcelable = source.getParcelableExtra(key);
        return parcelable instanceof Intent ? (Intent) parcelable : null;
    }

    private void startForegroundNotification() {
        Intent launchIntent = new Intent(this, MainActivity.class);
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                0,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("Omin USB Mirror")
                .setContentText("Captura de tela ativa; aguardando o receptor Windows")
                .setOngoing(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setContentIntent(pendingIntent)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void startCapture(int resultCode, Intent projectionData, int profile) throws Exception {
        MediaProjectionManager manager = (MediaProjectionManager)
                getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        projection = manager.getMediaProjection(resultCode, projectionData);
        if (projection == null) {
            throw new IllegalStateException("MediaProjection indisponível");
        }
        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                stopCapture();
                stopSelf();
            }
        }, null);

        ScreenSize screenSize = getScreenSize();
        CaptureProfile captureProfile = CaptureProfile.fromSelection(profile);
        ScreenSize outputSize = captureProfile.resize(screenSize);

        MediaFormat format = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC,
                outputSize.width,
                outputSize.height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, captureProfile.bitRate);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, captureProfile.frameRate);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            format.setInteger(MediaFormat.KEY_LATENCY, 0);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            format.setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1);
        }

        encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        inputSurface = encoder.createInputSurface();
        encoder.start();
        codecConfig = readCodecConfig(encoder.getOutputFormat());

        virtualDisplay = projection.createVirtualDisplay(
                "OminUsbMirror",
                outputSize.width,
                outputSize.height,
                getResources().getDisplayMetrics().densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                inputSurface,
                null,
                null);

        stopping.set(false);
        RUNNING.set(true);
        streamThread = new Thread(() -> streamLoop(outputSize, captureProfile), "omin-usb-stream");
        streamThread.start();
    }

    private void streamLoop(ScreenSize outputSize, CaptureProfile profile) {
        try (ServerSocket listener = new ServerSocket(PORT)) {
            serverSocket = listener;
            listener.setReuseAddress(true);
            while (!stopping.get()) {
                try (Socket client = listener.accept()) {
                    client.setTcpNoDelay(true);
                    streamToClient(client, outputSize, profile);
                } catch (IOException ignored) {
                    if (!stopping.get()) {
                        // O receptor pode reiniciar; volte a aceitar outra conexão.
                    }
                }
            }
        } catch (IOException ignored) {
            // O serviço será encerrado pelo ciclo de vida normal caso a porta falhe.
        } finally {
            serverSocket = null;
        }
    }

    private void streamToClient(Socket client, ScreenSize outputSize, CaptureProfile profile)
            throws IOException {
        DataOutputStream output = new DataOutputStream(
                new BufferedOutputStream(client.getOutputStream(), 64 * 1024));
        output.write(MAGIC);
        output.writeInt(1); // versão do protocolo
        output.writeInt(outputSize.width);
        output.writeInt(outputSize.height);
        output.writeInt(profile.frameRate);
        output.writeInt(profile.bitRate);
        output.flush();
        if (codecConfig != null && codecConfig.length > 0) {
            writePacket(output, 0L, MediaCodec.BUFFER_FLAG_CODEC_CONFIG, codecConfig);
            output.flush();
        }

        MediaCodec.BufferInfo bufferInfo = new MediaCodec.BufferInfo();
        while (!stopping.get() && !client.isClosed()) {
            int index = encoder.dequeueOutputBuffer(bufferInfo, 100_000);
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                continue;
            }
            if (index < 0) {
                continue;
            }

            ByteBuffer encoded = encoder.getOutputBuffer(index);
            if (encoded != null && bufferInfo.size > 0) {
                encoded.position(bufferInfo.offset);
                encoded.limit(bufferInfo.offset + bufferInfo.size);
                byte[] payload = new byte[bufferInfo.size];
                encoded.get(payload);
                writePacket(output, bufferInfo.presentationTimeUs, bufferInfo.flags, payload);
                output.flush();
            }
            encoder.releaseOutputBuffer(index, false);
        }
    }

    private void writePacket(DataOutputStream output, long presentationTimeUs, int flags,
                             byte[] payload) throws IOException {
        output.writeInt(payload.length);
        output.writeLong(presentationTimeUs);
        output.writeInt(flags);
        output.write(payload);
    }

    private byte[] readCodecConfig(MediaFormat outputFormat) {
        if (!outputFormat.containsKey("csd-0") && !outputFormat.containsKey("csd-1")) {
            return null;
        }
        byte[] first = readFormatBuffer(outputFormat, "csd-0");
        byte[] second = readFormatBuffer(outputFormat, "csd-1");
        byte[] combined = new byte[first.length + second.length];
        System.arraycopy(first, 0, combined, 0, first.length);
        System.arraycopy(second, 0, combined, first.length, second.length);
        return combined;
    }

    private byte[] readFormatBuffer(MediaFormat format, String key) {
        ByteBuffer buffer = format.getByteBuffer(key);
        if (buffer == null) {
            return new byte[0];
        }
        ByteBuffer copy = buffer.duplicate();
        byte[] bytes = new byte[copy.remaining()];
        copy.get(bytes);
        return bytes;
    }

    private ScreenSize getScreenSize() {
        WindowManager windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Rect bounds = windowManager.getMaximumWindowMetrics().getBounds();
            return new ScreenSize(bounds.width(), bounds.height());
        }
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        return new ScreenSize(metrics.widthPixels, metrics.heightPixels);
    }

    private void stopCapture() {
        if (!stopping.compareAndSet(false, true)) {
            return;
        }
        RUNNING.set(false);
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
                // Nada a fazer durante o encerramento.
            }
        }
        if (streamThread != null && streamThread != Thread.currentThread()) {
            streamThread.interrupt();
        }
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (inputSurface != null) {
            inputSurface.release();
            inputSurface = null;
        }
        codecConfig = null;
        if (encoder != null) {
            try {
                encoder.stop();
            } catch (IllegalStateException ignored) {
                // O codec pode já ter sido interrompido pelo sistema.
            }
            encoder.release();
            encoder = null;
        }
        if (projection != null) {
            projection.stop();
            projection = null;
        }
    }

    @Override
    public void onDestroy() {
        stopCapture();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Espelhamento USB",
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Estado da captura de tela do Omin USB Mirror");
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(channel);
    }

    private static final class ScreenSize {
        final int width;
        final int height;

        ScreenSize(int width, int height) {
            this.width = Math.max(2, width - (width % 2));
            this.height = Math.max(2, height - (height % 2));
        }
    }

    private static final class CaptureProfile {
        final int maxDimension;
        final int bitRate;
        final int frameRate;

        CaptureProfile(int maxDimension, int bitRate, int frameRate) {
            this.maxDimension = maxDimension;
            this.bitRate = bitRate;
            this.frameRate = frameRate;
        }

        static CaptureProfile fromSelection(int selection) {
            switch (selection) {
                case 1:
                    return new CaptureProfile(1600, 8_000_000, 60);
                case 2:
                    return new CaptureProfile(0, 12_000_000, 30);
                default:
                    return new CaptureProfile(1280, 4_000_000, 60);
            }
        }

        ScreenSize resize(ScreenSize input) {
            if (maxDimension <= 0 || Math.max(input.width, input.height) <= maxDimension) {
                return input;
            }
            double scale = maxDimension / (double) Math.max(input.width, input.height);
            return new ScreenSize((int) Math.round(input.width * scale),
                    (int) Math.round(input.height * scale));
        }
    }
}
