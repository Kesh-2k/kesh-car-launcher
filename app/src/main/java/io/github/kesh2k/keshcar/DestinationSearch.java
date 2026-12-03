package io.github.kesh2k.keshcar;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.location.Address;
import android.location.Geocoder;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.Editable;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.osmdroid.util.GeoPoint;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;

final class DestinationSearch {
  private static final int RESULT_LIMIT = 6;
  private static final int HISTORY_LIMIT = 8;
  private static final int INK = 0xFF182732;
  private static final int MUTED = 0xFF516572;

  private final Home home;
  private final Executor worker;
  private final SharedPreferences history;
  private final LinearLayout panel, choices;
  private final EditText query;
  private final Button submit, clearHistory;
  private final TextView status;
  private final ListView results;
  private final List<Place> places = new ArrayList<>();
  private final List<Place> recent = new ArrayList<>();
  private boolean expanded, busy;
  private int generation;

  DestinationSearch(Home home, FrameLayout viewport, Executor worker,
                    BiConsumer<GeoPoint, String> select, Runnable pickOnMap) {
    this.home = home;
    this.worker = worker;
    history = home.getSharedPreferences("destination_history", Context.MODE_PRIVATE);
    loadHistory();
    panel = new LinearLayout(home);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setPadding(home.dp(12), home.dp(4), home.dp(8), home.dp(4));
    panel.setElevation(home.dp(8));
    panel.setFocusableInTouchMode(true);
    GradientDrawable background = new GradientDrawable();
    background.setColor(Color.WHITE);
    background.setCornerRadius(home.dp(12));
    background.setStroke(home.dp(1), 0xFFD9E2E7);
    panel.setBackground(background);

    LinearLayout searchRow = new LinearLayout(home);
    searchRow.setGravity(Gravity.CENTER_VERTICAL);
    panel.addView(searchRow, new LinearLayout.LayoutParams(-1, -2));

    query = new EditText(home);
    query.setSingleLine(true);
    query.setHint(R.string.destination_query);
    query.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
    query.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
    query.setTextColor(INK);
    query.setHintTextColor(MUTED);
    query.setTextSize(16);
    query.setBackground(null);
    query.setPadding(home.dp(4), 0, home.dp(4), 0);
    searchRow.addView(query, new LinearLayout.LayoutParams(0, home.dp(48), 1));
    submit = control(R.string.destination_search);
    searchRow.addView(submit);
    submit.setOnClickListener(v -> {
      if (query.getText().toString().trim().isEmpty()) focusQuery();
      else search();
    });

    choices = new LinearLayout(home);
    choices.setOrientation(LinearLayout.VERTICAL);
    choices.setVisibility(View.GONE);
    panel.addView(choices, new LinearLayout.LayoutParams(-1, -2));

    status = new TextView(home);
    status.setTextColor(MUTED);
    status.setPadding(home.dp(4), home.dp(6), home.dp(4), home.dp(6));
    status.setVisibility(View.GONE);
    status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    choices.addView(status);

    results = new ListView(home);
    results.setVisibility(View.GONE);
    choices.addView(results, new LinearLayout.LayoutParams(-1, 0));

    LinearLayout tools = new LinearLayout(home);
    choices.addView(tools);
    Button pick = control(R.string.destination_pick_on_map);
    pick.setOnClickListener(v -> {
      collapse();
      pickOnMap.run();
    });
    tools.addView(pick);
    clearHistory = control(R.string.destination_clear_history);
    clearHistory.setOnClickListener(v -> {
      recent.clear();
      history.edit().remove("places").apply();
      showRecent();
    });
    tools.addView(clearHistory);

    results.setOnItemClickListener((parent, view, position, id) -> {
      Place place = places.get(position);
      remember(place);
      collapse();
      select.accept(place.point, place.label);
    });
    query.setOnFocusChangeListener((v, focused) -> {
      if (focused && !expanded) {
        expanded = true;
        choices.setVisibility(View.VISIBLE);
        showRecent();
      }
    });
    query.addTextChangedListener(new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
      @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
        if (!expanded) return;
        generation++;
        busy = false;
        showRecent();
      }
      @Override public void afterTextChanged(Editable s) {}
    });
    query.setOnEditorActionListener((view, action, event) -> {
      if (action != EditorInfo.IME_ACTION_SEARCH) return false;
      search();
      return true;
    });

    FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(home.dp(420), -2, Gravity.TOP | Gravity.START);
    layout.setMargins(home.dp(14), home.dp(14), home.dp(14), 0);
    panel.setVisibility(View.GONE);
    viewport.addView(panel, layout);
    viewport.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
      int width = Math.min(home.dp(420), right - left - home.dp(28));
      if (width > 0 && width != layout.width) {
        layout.width = width;
        panel.setLayoutParams(layout);
      }
    });
  }

  void setVisible(boolean visible) {
    if (!visible) collapse();
    panel.setVisibility(visible ? View.VISIBLE : View.GONE);
  }

  boolean collapse() {
    if (!expanded) return false;
    expanded = false;
    generation++;
    busy = false;
    hideKeyboard();
    panel.requestFocus();
    query.setText("");
    choices.setVisibility(View.GONE);
    return true;
  }

  private Button control(int label) {
    Button button = new Button(home, null, android.R.attr.borderlessButtonStyle);
    button.setText(label);
    button.setTextColor(INK);
    button.setAllCaps(false);
    return button;
  }

  private void focusQuery() {
    query.requestFocus();
    keyboard().showSoftInput(query, InputMethodManager.SHOW_IMPLICIT);
  }

  private InputMethodManager keyboard() {
    return (InputMethodManager) home.getSystemService(Context.INPUT_METHOD_SERVICE);
  }

  private void hideKeyboard() {
    keyboard().hideSoftInputFromWindow(query.getWindowToken(), 0);
  }

  private void search() {
    String text = query.getText().toString().trim();
    if (text.isEmpty() || busy) return;
    hideKeyboard();
    busy = true;
    int request = ++generation;
    showResults(new ArrayList<>(), R.string.destination_searching);
    worker.execute(() -> {
      try {
        List<Place> found = find(text);
        home.runOnUiThread(() -> finishSearch(request, found, found.isEmpty() ? R.string.destination_no_results : 0));
      } catch (IOException | RuntimeException error) {
        home.runOnUiThread(() -> finishSearch(request, new ArrayList<>(), R.string.destination_search_unavailable));
      }
    });
  }

  private List<Place> find(String text) throws IOException {
    if (!Geocoder.isPresent()) throw new IOException("Android geocoder unavailable");
    List<Address> matches = new Geocoder(home, Locale.getDefault()).getFromLocationName(text, RESULT_LIMIT);
    List<Place> found = new ArrayList<>();
    if (matches == null) return found;
    for (Address address : matches) {
      if (!address.hasLatitude() || !address.hasLongitude()) continue;
      String label = address.getAddressLine(0);
      if (label == null || label.trim().isEmpty()) label = address.getFeatureName();
      if (label == null || label.trim().isEmpty()) label = text;
      Place place = new Place(new GeoPoint(address.getLatitude(), address.getLongitude()), label, text);
      if (!found.contains(place)) found.add(place);
    }
    return found;
  }

  private void finishSearch(int request, List<Place> found, int message) {
    if (!expanded || request != generation) return;
    busy = false;
    showResults(found, message);
  }

  private void showRecent() {
    String term = query.getText().toString().trim().toLowerCase(Locale.ROOT);
    List<Place> matches = new ArrayList<>();
    for (Place place : recent) {
      if (place.label.toLowerCase(Locale.ROOT).contains(term) || place.query.toLowerCase(Locale.ROOT).contains(term)) {
        matches.add(place);
      }
    }
    showResults(matches, matches.isEmpty() ? 0 : R.string.destination_recent);
  }

  private void showResults(List<Place> found, int message) {
    places.clear();
    places.addAll(found);
    List<String> labels = new ArrayList<>(found.size());
    for (Place place : found) labels.add(place.label);
    results.setAdapter(new ArrayAdapter<String>(home, android.R.layout.simple_list_item_1, labels) {
      @Override public View getView(int position, View convertView, android.view.ViewGroup parent) {
        TextView row = (TextView) super.getView(position, convertView, parent);
        row.setTextColor(INK);
        row.setMaxLines(2);
        row.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return row;
      }
    });
    results.getLayoutParams().height = home.dp(Math.min(4, labels.size()) * 56);
    results.setVisibility(labels.isEmpty() ? View.GONE : View.VISIBLE);
    clearHistory.setVisibility(message == R.string.destination_recent ? View.VISIBLE : View.GONE);
    if (message != 0) status.setText(message);
    status.setVisibility(message == 0 ? View.GONE : View.VISIBLE);
  }

  private void loadHistory() {
    try {
      JSONArray saved = new JSONArray(history.getString("places", "[]"));
      for (int i = 0; i < Math.min(saved.length(), HISTORY_LIMIT); i++) {
        JSONObject item = saved.getJSONObject(i);
        recent.add(new Place(new GeoPoint(item.getDouble("lat"), item.getDouble("lon")),
            item.getString("label"), item.optString("query")));
      }
    } catch (JSONException ignored) {}
  }

  private void remember(Place selected) {
    recent.removeIf(place -> place.point.equals(selected.point) && place.label.equals(selected.label));
    recent.add(0, selected);
    if (recent.size() > HISTORY_LIMIT) recent.remove(HISTORY_LIMIT);
    JSONArray saved = new JSONArray();
    for (Place place : recent) {
      JSONObject item = new JSONObject();
      try {
        item.put("lat", place.point.getLatitude());
        item.put("lon", place.point.getLongitude());
        item.put("label", place.label);
        item.put("query", place.query);
        saved.put(item);
      } catch (JSONException ignored) {}
    }
    history.edit().putString("places", saved.toString()).apply();
  }

  private record Place(GeoPoint point, String label, String query) {}
}
