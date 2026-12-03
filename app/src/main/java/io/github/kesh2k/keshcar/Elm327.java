package io.github.kesh2k.keshcar;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

final class Elm327 implements Closeable {
  interface Connector {
    void open(Elm327 session) throws IOException;
  }

  interface Listener {
    void ready();
    void reading(Integer coolant, Double voltage, Double oxygen, Double litresPerHour, Double economy, boolean estimated);
    void failed();
  }

  private final Connector connector;
  private final Listener listener;
  private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
  private volatile boolean closed;
  private Closeable transport;
  private InputStream input;
  private OutputStream output;

  Elm327(Connector connector, Listener listener) {
    this.connector = connector;
    this.listener = listener;
  }

  synchronized void attach(Closeable channel) throws IOException {
    if (closed) {
      channel.close();
      throw new IOException("Connection cancelled");
    }
    transport = channel;
  }

  void streams(InputStream in, OutputStream out) {
    input = in;
    output = out;
  }

  void start() {
    new Thread(this::poll, "X-Trail OBD").start();
  }

  private void poll() {
    try {
      timed(() -> { connector.open(this); return null; });
      for (String setting : new String[]{"ATE0", "ATL0", "ATH0", "ATSP0"}) {
        if (!command(setting).toUpperCase(Locale.ROOT).contains("OK")) throw new IOException("ELM setup rejected");
      }
      listener.ready();
      while (!closed) {
        Integer coolant = pid("0105", 1);
        Integer voltage = pid("0142", 2);
        Integer oxygen = pid("0114", 2);
        Integer speed = pid("010D", 1);
        Integer fuelRate = pid("015E", 2);
        Integer maf = fuelRate == null ? pid("0110", 2) : null;
        Double litres = null;
        if (fuelRate != null) litres = fuelRate * 0.05;
        else if (maf != null) litres = maf * 36.0 / (14.7 * 745.0);
        Double economy = speed != null && speed > 0 && litres != null && litres > 0 ? speed / litres : null;
        listener.reading(coolant == null ? null : coolant - 40, voltage == null ? null : voltage / 1000.0,
            oxygen == null ? null : (oxygen >> 8) * 0.005, litres, economy, maf != null);
        Thread.sleep(650);
      }
    } catch (IOException | RuntimeException e) {
      if (!closed) listener.failed();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } finally {
      close();
    }
  }

  private interface Operation<T> { T run() throws IOException; }

  private <T> T timed(Operation<T> operation) throws IOException {
    ScheduledFuture<?> timeout = timer.schedule(this::closeTransport, 7, TimeUnit.SECONDS);
    try {
      return operation.run();
    } finally {
      timeout.cancel(false);
    }
  }

  private Integer pid(String request, int bytes) throws IOException {
    return decode(command(request), request.substring(2), bytes);
  }

  private String command(String request) throws IOException {
    return timed(() -> {
      output.write((request + "\r").getBytes(StandardCharsets.US_ASCII));
      output.flush();
      StringBuilder reply = new StringBuilder();
      for (int next; (next = input.read()) != -1;) {
        if (next == '>') return reply.toString();
        if (reply.length() >= 8192) throw new IOException("ELM reply too large");
        reply.append((char) next);
      }
      throw new IOException("ELM connection closed");
    });
  }

  static Integer decode(String reply, String pid, int bytes) {
    String prefix = "41" + pid;
    for (String line : reply.toUpperCase(Locale.ROOT).split("[\r\n]")) {
      String hex = line.replace(" ", "").replace("\t", "");
      if (!hex.startsWith(prefix) || hex.length() < prefix.length() + bytes * 2) continue;
      try {
        return Integer.parseInt(hex.substring(prefix.length(), prefix.length() + bytes * 2), 16);
      } catch (NumberFormatException ignored) {}
    }
    return null;
  }

  private synchronized void closeTransport() {
    if (transport != null) {
      try { transport.close(); } catch (IOException ignored) {}
    }
  }

  @Override public synchronized void close() {
    if (closed) return;
    closed = true;
    closeTransport();
    timer.shutdownNow();
  }
}
