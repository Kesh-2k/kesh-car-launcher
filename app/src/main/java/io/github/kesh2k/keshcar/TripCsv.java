package io.github.kesh2k.keshcar;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

final class TripCsv {
  private static final String HEADER = "timestamp_ms,elapsed_s,speed_kmh,cvt_c,coolant_c,battery_v,o2_v,fuel_used_l,fuel_economy_km_l";
  private final File folder;
  private File activeFile;
  private boolean legacySchema;

  TripCsv(File files) {
    folder = new File(files, "trips");
  }

  void record(long trip, long time, float speed) throws IOException {
    if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Could not create trip folder");
    File file = new File(folder, "trip-" + trip + ".csv");
    boolean addHeader = file.length() == 0;
    if (addHeader || !file.equals(activeFile)) {
      legacySchema = false;
      if (!addHeader) {
        try (BufferedReader in = open(file)) {
          String header = in.readLine();
          legacySchema = header != null && header.endsWith(",throttle_pct");
        }
      }
      activeFile = file;
    }
    try (BufferedWriter out = new BufferedWriter(new OutputStreamWriter(
        new FileOutputStream(file, true), StandardCharsets.UTF_8))) {
      if (addHeader) {
        out.write(HEADER);
        out.newLine();
      }
      out.write(time + "," + (time - trip) / 1000.0 + "," + speed + (legacySchema ? ",,,,," : ",,,,,,"));
      out.newLine();
    }
  }

  File[] list() {
    File[] files = folder.listFiles((dir, name) -> name.matches("trip-[0-9]+\\.csv"));
    if (files == null) return new File[0];
    Arrays.sort(files, Comparator.comparingLong(TripCsv::startTime).reversed());
    return files;
  }

  static long startTime(File file) {
    String name = file.getName();
    return Long.parseLong(name.substring(5, name.length() - 4));
  }

  private BufferedReader open(File file) throws IOException {
    return new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8));
  }

  List<float[]> fuelChart(File file) throws IOException {
    List<float[]> points = new ArrayList<>();
    if (file == null) return points;
    float[] last = null;
    int stride = 1, index = 0;
    try (BufferedReader in = open(file)) {
      String header = in.readLine();
      if (header == null) return points;
      List<String> columns = Arrays.asList(header.split(",", -1));
      int timeColumn = columns.indexOf("elapsed_s");
      int fuelColumn = columns.indexOf("fuel_used_l");
      if (timeColumn < 0 || fuelColumn < 0) return points;
      for (String line; (line = in.readLine()) != null;) {
        String[] fields = line.split(",", -1);
        if (fields.length <= Math.max(timeColumn, fuelColumn) || fields[fuelColumn].isEmpty()) continue;
        try {
          float elapsed = Float.parseFloat(fields[timeColumn]), litres = Float.parseFloat(fields[fuelColumn]);
          if (!Float.isFinite(elapsed) || !Float.isFinite(litres) || elapsed < 0 || litres < 0) continue;
          last = new float[]{elapsed, litres};
          if (index++ % stride != 0) continue;
          points.add(last);
          if (points.size() == 360) {
            for (int i = points.size() - 1; i >= 0; i -= 2) points.remove(i);
            stride *= 2;
          }
        } catch (NumberFormatException ignored) {
          // A partial row after an interrupted write does not invalidate earlier samples.
        }
      }
    }
    if (last != null && points.get(points.size() - 1) != last) points.add(last);
    return points;
  }

  void copy(File file, OutputStream out) throws IOException {
    try (FileInputStream in = new FileInputStream(file)) {
      byte[] buffer = new byte[8192];
      for (int n; (n = in.read(buffer)) != -1;) out.write(buffer, 0, n);
    }
  }
}
