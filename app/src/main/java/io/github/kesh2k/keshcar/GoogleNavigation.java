package io.github.kesh2k.keshcar;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.location.Location;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.gms.maps.CameraUpdateFactory;
import com.google.android.gms.maps.GoogleMap;
import com.google.android.gms.maps.model.LatLng;
import com.google.android.gms.net.CronetProviderInstaller;
import com.google.android.libraries.navigation.NavigationApi;
import com.google.android.libraries.navigation.NavigationView;
import com.google.android.libraries.navigation.Navigator;
import com.google.android.libraries.navigation.TimeAndDistance;
import com.google.android.libraries.navigation.Waypoint;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class GoogleNavigation {
  private static final int ROUTE_LIMIT = 800;
  private static final long DAY_MS = 86_400_000L;
  private static final int QUOTA_DAYS = 32;

  private final Home home;
  private final FrameLayout viewport;
  private final Button action, cancel;
  private final TextView status;
  private final ExecutorService searchWorker = Executors.newSingleThreadExecutor();
  private final SharedPreferences usage;
  final View panel;

  private NavigationView view;
  private GoogleMap map;
  private Navigator navigator;
  private Waypoint retryDestination;
  private String retryLabel;
  private final DestinationSearch search;
  private boolean active, started, resumed, initializing, closed, centered, selecting, loading, preview, guiding;
  private int generation;

  GoogleNavigation(Home home) {
    this.home = home;
    usage = home.getSharedPreferences("google_navigation_usage", Context.MODE_PRIVATE);
    LinearLayout column = new LinearLayout(home);
    column.setOrientation(LinearLayout.VERTICAL);
    column.setBackground(home.glassBackground(home.dp(26)));
    viewport = new FrameLayout(home);
    column.addView(viewport, new LinearLayout.LayoutParams(-1, 0, 1));

    LinearLayout controls = new LinearLayout(home);
    controls.setGravity(Gravity.CENTER_VERTICAL);
    controls.setPadding(home.dp(12), home.dp(4), home.dp(12), home.dp(4));
    status = home.text(15, Home.TXT, "sans-serif-medium");
    status.setMaxLines(2);
    status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    controls.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
    Button legal = new Button(home);
    legal.setText(R.string.google_navigation_legal);
    legal.setOnClickListener(v -> showNotices());
    controls.addView(legal);
    cancel = new Button(home);
    cancel.setText(android.R.string.cancel);
    cancel.setVisibility(View.GONE);
    cancel.setOnClickListener(v -> endRoute());
    controls.addView(cancel);
    action = new Button(home);
    action.setText(R.string.google_navigation_retry);
    action.setOnClickListener(v -> {
      if (guiding) endRoute();
      else if (preview) startGuidance();
      else if (selecting) {
        selecting = false;
        ready();
      } else if (retryDestination != null) {
        loadRoute(retryDestination, retryLabel);
      } else if (navigator == null) openNavigation();
    });
    controls.addView(action);
    column.addView(controls, new LinearLayout.LayoutParams(-1, -2));
    search = new DestinationSearch(home, viewport, searchWorker,
        (point, label) -> previewRoute(point.getLatitude(), point.getLongitude(), label), this::pickOnMap);
    panel = column;
  }

  void setActive(boolean active) {
    this.active = active;
    if (active && resumed) openNavigation();
    else if (!active) search.collapse();
  }

  boolean collapseSearch() {
    return search.collapse();
  }

  void onStart() {
    started = true;
    if (view != null) view.onStart();
  }

  void onResume() {
    resumed = true;
    if (view != null) view.onResume();
    if (active) openNavigation();
  }

  void onPause() {
    resumed = false;
    if (view != null) view.onPause();
  }

  void onStop() {
    started = false;
    if (view != null) view.onStop();
  }

  void onConfigurationChanged(Configuration configuration) {
    if (view != null) view.onConfigurationChanged(configuration);
  }

  void onSaveInstanceState(android.os.Bundle state) {
    if (view != null) view.onSaveInstanceState(state);
  }

  void onTrimMemory(int level) {
    if (view != null) view.onTrimMemory(level);
  }

  void close() {
    closed = true;
    search.collapse();
    searchWorker.shutdownNow();
    if (navigator != null) {
      navigator.stopGuidance();
      navigator.clearDestinations();
      navigator.cleanup();
    }
    if (view != null) view.onDestroy();
  }

  void onLocation(Location fix) {
    if (!active || map == null || centered || loading || preview || guiding || fix == null) return;
    map.moveCamera(CameraUpdateFactory.newLatLngZoom(new LatLng(fix.getLatitude(), fix.getLongitude()), 16));
    centered = true;
  }

  private void openNavigation() {
    if (!BuildConfig.GOOGLE_MAPS_CONFIGURED) {
      showMessage(R.string.google_navigation_key);
      action.setEnabled(false);
      return;
    }
    if (home.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
      showMessage(R.string.google_navigation_location);
      return;
    }
    if (initializing || navigator != null) return;
    initializing = true;
    action.setEnabled(false);
    showMessage(R.string.google_navigation_connecting);
    CronetProviderInstaller.installProvider(home.getApplicationContext()).addOnCompleteListener(task -> {
      if (closed) return;
      if (!task.isSuccessful()) {
        android.util.Log.w("XTrailNavigation", "Google Play services transport unavailable; using SDK fallback");
      }
      if (active && resumed) initializeNavigator();
      else initializing = false;
    });
  }

  private void initializeNavigator() {
    NavigationApi.getNavigator(home, new NavigationApi.NavigatorListener() {
      @Override public void onNavigatorReady(Navigator readyNavigator) {
        if (closed) return;
        initializing = false;
        navigator = readyNavigator;
        navigator.addArrivalListener(event -> {
          if (event.isFinalDestination()) {
            endRoute();
            showMessage(R.string.traffic_arrived);
          }
        });
        view = new NavigationView(home);
        viewport.addView(view, 0, new FrameLayout.LayoutParams(-1, -1));
        view.onCreate(null);
        if (started) view.onStart();
        if (resumed) view.onResume();
        view.setNavigationUiEnabled(false);
        view.getMapAsync(readyMap -> {
          if (closed) return;
          map = readyMap;
          if (home.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
              == PackageManager.PERMISSION_GRANTED) map.setMyLocationEnabled(true);
          map.getUiSettings().setMyLocationButtonEnabled(true);
          map.setOnMapClickListener(point -> {
            if (selecting) previewRoute(point.latitude, point.longitude, home.getString(R.string.destination_pin));
            else search.collapse();
          });
          onLocation(home.lastLoc);
          ready();
        });
      }

      @Override public void onError(int errorCode) {
        if (closed) return;
        initializing = false;
        action.setEnabled(true);
        showMessage(switch (errorCode) {
          case NavigationApi.ErrorCode.NOT_AUTHORIZED -> R.string.google_navigation_auth;
          case NavigationApi.ErrorCode.TERMS_NOT_ACCEPTED -> R.string.google_navigation_terms;
          case NavigationApi.ErrorCode.LOCATION_PERMISSION_MISSING -> R.string.google_navigation_location;
          default -> R.string.google_navigation_unavailable;
        });
      }
    });
  }

  private void pickOnMap() {
    selecting = true;
    retryDestination = null;
    search.setVisible(false);
    action.setText(android.R.string.cancel);
    action.setVisibility(View.VISIBLE);
    showMessage(R.string.traffic_pick_destination);
  }

  private void previewRoute(double latitude, double longitude, String label) {
    selecting = false;
    loadRoute(Waypoint.builder().setLatLng(latitude, longitude).setTitle(label).build(), label);
  }

  private void loadRoute(Waypoint destination, String label) {
    retryDestination = null;
    if (!reserveRoute()) {
      ready();
      showMessage(R.string.traffic_limit);
      return;
    }
    loading = true;
    search.setVisible(false);
    action.setVisibility(View.GONE);
    action.setEnabled(false);
    cancel.setVisibility(View.VISIBLE);
    showMessage(R.string.traffic_loading);
    int request = ++generation;
    navigator.setDestination(destination).setOnResultListener(result -> {
      if (closed || request != generation) return;
      if (result != Navigator.RouteStatus.OK) {
        android.util.Log.w("XTrailNavigation", "Google route request returned " + result);
        endRoute();
        if (result == Navigator.RouteStatus.NETWORK_ERROR) {
          retryDestination = destination;
          retryLabel = label;
          action.setText(R.string.google_navigation_retry);
          action.setVisibility(View.VISIBLE);
        }
        showMessage(switch (result) {
          case LOCATION_UNKNOWN -> R.string.traffic_waiting_gps;
          case LOCATION_DISABLED -> R.string.google_navigation_location;
          case NETWORK_ERROR -> R.string.google_navigation_network;
          case QUOTA_CHECK_FAILED -> R.string.google_navigation_quota;
          default -> R.string.traffic_no_route;
        });
        return;
      }
      loading = false;
      preview = true;
      action.setText(R.string.google_navigation_start);
      action.setEnabled(true);
      action.setVisibility(View.VISIBLE);
      view.showRouteOverview();
      TimeAndDistance estimate = navigator.getCurrentTimeAndDistance();
      status.setText(estimate == null ? label : home.getString(R.string.google_navigation_preview, label,
          (int) Math.ceil(estimate.getSeconds() / 60.0), estimate.getMeters() / 1000.0));
    });
  }

  private void startGuidance() {
    preview = false;
    guiding = true;
    cancel.setVisibility(View.GONE);
    status.setText("");
    action.setText(R.string.traffic_end);
    view.setNavigationUiEnabled(true);
    navigator.startGuidance();
    map.followMyLocation(GoogleMap.CameraPerspective.TILTED);
  }

  private void endRoute() {
    generation++;
    retryDestination = null;
    if (navigator != null && (loading || preview || guiding)) {
      if (guiding) navigator.stopGuidance();
      navigator.clearDestinations();
    }
    loading = false;
    preview = false;
    guiding = false;
    selecting = false;
    if (view != null) view.setNavigationUiEnabled(false);
    ready();
  }

  private void ready() {
    cancel.setVisibility(View.GONE);
    action.setEnabled(true);
    action.setVisibility(View.GONE);
    search.setVisible(true);
    status.setText("");
  }

  private void showMessage(int message) {
    status.setText(message);
  }

  private boolean reserveRoute() {
    long today = System.currentTimeMillis() / DAY_MS;
    String key = Long.toString(today);
    int count = 0;
    SharedPreferences.Editor update = usage.edit();
    for (var entry : usage.getAll().entrySet()) {
      if (Long.parseLong(entry.getKey()) <= today - QUOTA_DAYS) update.remove(entry.getKey());
      else count += (Integer) entry.getValue();
    }
    return count < ROUTE_LIMIT && update.putInt(key, usage.getInt(key, 0) + 1).commit();
  }

  private void showNotices() {
    TextView text = new TextView(home);
    text.setPadding(home.dp(20), home.dp(12), home.dp(20), home.dp(12));
    text.append(home.getString(R.string.google_navigation_policies));
    try (InputStream stream = home.getAssets().open("google-navigation/LICENSE");
         Scanner reader = new Scanner(stream, StandardCharsets.UTF_8.name()).useDelimiter("\\A")) {
      if (reader.hasNext()) text.append("\n\n" + reader.next());
    } catch (java.io.IOException ignored) {}
    text.setAutoLinkMask(android.text.util.Linkify.WEB_URLS);
    ScrollView scroll = new ScrollView(home);
    scroll.addView(text);
    new AlertDialog.Builder(home).setTitle(R.string.google_navigation_legal).setView(scroll)
        .setPositiveButton(android.R.string.ok, null).show();
  }
}
