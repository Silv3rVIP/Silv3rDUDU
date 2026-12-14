package com.passatb7.headunit.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import com.passatb7.headunit.HeadunitMasterService;
import com.passatb7.headunit.PhoneStore;
import com.passatb7.headunit.UiKit;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Streamlined In-Car Hands-Free Dialer View (Favorites, Contacts, Recents + T9 Dialpad).
 * BT/VoIP setup & permissions live in Settings so driving phone screens stay distraction-free.
 */
public final class PhoneDialerView extends LinearLayout {
    private static final int TAB_FAV = 0;
    private static final int TAB_CONTACTS = 1;
    private static final int TAB_RECENTS = 2;

    private final Button[] tabBtns = new Button[3];
    private final EditText etSearch;
    private final TextView tvT9Banner;
    private final ListView listView;
    private final TextView tvDialInput;
    private final TextView tvMatchHint;
    private final StringBuilder dialBuffer = new StringBuilder();
    private final List<Object> displayedRows = new ArrayList<>();
    private final RowAdapter adapter = new RowAdapter();
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("dd.MM HH:mm", Locale.getDefault());

    private int currentTab = TAB_FAV;
    private HeadunitMasterService service;

    public PhoneDialerView(Context ctx) {
        super(ctx);
        setOrientation(HORIZONTAL);

        // Left Card: Favorites / Contacts / Recent
        LinearLayout leftCard = UiKit.makeCard(ctx, UiKit.BG_PANEL, UiKit.BORDER_SUBTLE, 12);
        LayoutParams leftLp = new LayoutParams(0, -1, 1.38f);
        leftLp.rightMargin = UiKit.dp(ctx, 10);
        addView(leftCard, leftLp);

        LinearLayout tabRow = new LinearLayout(ctx);
        tabRow.setOrientation(HORIZONTAL);
        leftCard.addView(tabRow, new LayoutParams(-1, UiKit.dp(ctx, 44)));

        String[] names = {"Favorites", "Contacts", "Recent"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            Button tb = UiKit.makeBtn(ctx, names[i], UiKit.BG_CARD, UiKit.BORDER_SUBTLE);
            tb.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    currentTab = idx;
                    if (idx == TAB_RECENTS && service != null) {
                        service.syncRecentsIfStale();
                    }
                    refresh(service);
                }
            });
            LayoutParams tlp = new LayoutParams(0, -1, 1f);
            if (i > 0) tlp.leftMargin = UiKit.dp(ctx, 6);
            tabRow.addView(tb, tlp);
            tabBtns[i] = tb;
        }
        Button btnSync = UiKit.makeBtn(ctx, "↻", UiKit.BG_CARD_ALT, UiKit.BORDER_SUBTLE);
        btnSync.setTextSize(16);
        btnSync.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (service != null) {
                    service.syncContacts();
                    service.requestCallLogSync();
                    Toast.makeText(getContext(), "Syncing contacts & recent calls...", Toast.LENGTH_SHORT).show();
                }
            }
        });
        LayoutParams syLp = new LayoutParams(UiKit.dp(ctx, 44), -1);
        syLp.leftMargin = UiKit.dp(ctx, 6);
        tabRow.addView(btnSync, syLp);

        tvT9Banner = new TextView(ctx);
        tvT9Banner.setTextColor(UiKit.ACCENT_CYAN);
        tvT9Banner.setTextSize(12);
        tvT9Banner.setTypeface(Typeface.DEFAULT_BOLD);
        tvT9Banner.setPadding(UiKit.dp(ctx, 10), UiKit.dp(ctx, 5), UiKit.dp(ctx, 10), UiKit.dp(ctx, 5));
        tvT9Banner.setBackground(UiKit.roundRect(ctx, 0xFF0F2942, 8f, UiKit.ACCENT_CYAN, 1f));
        tvT9Banner.setVisibility(GONE);
        LayoutParams t9Lp = new LayoutParams(-1, -2);
        t9Lp.topMargin = UiKit.dp(ctx, 8);
        leftCard.addView(tvT9Banner, t9Lp);

        etSearch = new EditText(ctx);
        etSearch.setHint("Search name, T9 digits (e.g. 7458452) or number...");
        etSearch.setHintTextColor(UiKit.TEXT_MUTED);
        etSearch.setTextColor(UiKit.TEXT_PRIMARY);
        etSearch.setTextSize(14);
        etSearch.setSingleLine(true);
        etSearch.setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 8), UiKit.dp(ctx, 14), UiKit.dp(ctx, 8));
        etSearch.setBackground(UiKit.roundRect(ctx, UiKit.BG_CARD, 10f, UiKit.BORDER_SUBTLE, 1f));
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { refreshList(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        LayoutParams sLp = new LayoutParams(-1, UiKit.dp(ctx, 42));
        sLp.topMargin = UiKit.dp(ctx, 8);
        leftCard.addView(etSearch, sLp);

        listView = new ListView(ctx);
        listView.setDividerHeight(UiKit.dp(ctx, 6));
        listView.setDivider(null);
        listView.setAdapter(adapter);
        LayoutParams lvLp = new LayoutParams(-1, 0, 1f);
        lvLp.topMargin = UiKit.dp(ctx, 8);
        leftCard.addView(listView, lvLp);

        // Right Card: T9 Dialpad
        LinearLayout rightCard = UiKit.makeCard(ctx, UiKit.BG_PANEL, UiKit.BORDER_SUBTLE, 12);
        addView(rightCard, new LayoutParams(0, -1, 1.0f));

        LinearLayout dispBox = new LinearLayout(ctx);
        dispBox.setOrientation(HORIZONTAL);
        dispBox.setGravity(Gravity.CENTER_VERTICAL);
        dispBox.setPadding(UiKit.dp(ctx, 12), UiKit.dp(ctx, 6), UiKit.dp(ctx, 8), UiKit.dp(ctx, 6));
        dispBox.setBackground(UiKit.roundRect(ctx, UiKit.BG_CARD, 12f, UiKit.BORDER_SUBTLE, 1f));
        rightCard.addView(dispBox, new LayoutParams(-1, UiKit.dp(ctx, 56)));

        tvDialInput = new TextView(ctx);
        tvDialInput.setTextColor(UiKit.TEXT_PRIMARY);
        tvDialInput.setTextSize(24);
        tvDialInput.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvDialInput.setSingleLine(true);
        tvDialInput.setEllipsize(TextUtils.TruncateAt.START);
        tvDialInput.setHint("Enter number");
        tvDialInput.setHintTextColor(UiKit.TEXT_MUTED);
        dispBox.addView(tvDialInput, new LayoutParams(0, -2, 1f));

        Button btnDel = UiKit.makeBtn(ctx, "⌫", 0xFF263449, UiKit.BORDER_SUBTLE);
        btnDel.setTextSize(17);
        btnDel.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                if (dialBuffer.length() > 0) { dialBuffer.deleteCharAt(dialBuffer.length() - 1); updateDialDisplay(); }
            }
        });
        btnDel.setOnLongClickListener(new OnLongClickListener() {
            @Override public boolean onLongClick(View v) { dialBuffer.setLength(0); updateDialDisplay(); return true; }
        });
        dispBox.addView(btnDel, new LayoutParams(UiKit.dp(ctx, 52), UiKit.dp(ctx, 42)));

        tvMatchHint = new TextView(ctx);
        tvMatchHint.setTextSize(12);
        tvMatchHint.setTextColor(UiKit.ACCENT_CYAN);
        tvMatchHint.setPadding(UiKit.dp(ctx, 4), UiKit.dp(ctx, 4), UiKit.dp(ctx, 4), UiKit.dp(ctx, 4));
        tvMatchHint.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                Object tag = v.getTag();
                if (tag instanceof String && !TextUtils.isEmpty((String) tag)) {
                    dialBuffer.setLength(0);
                    dialBuffer.append((String) tag);
                    updateDialDisplay();
                }
            }
        });
        rightCard.addView(tvMatchHint, new LayoutParams(-1, UiKit.dp(ctx, 26)));

        GridLayout grid = new GridLayout(ctx);
        grid.setColumnCount(3);
        grid.setRowCount(4);
        rightCard.addView(grid, new LayoutParams(-1, 0, 1f));
        String[] labels = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0 / +", "#"};
        String[] sub = {"", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ", "", "+", ""};
        for (int i = 0; i < labels.length; i++) {
            final String mainDigit = i == 10 ? "0" : labels[i];
            Button kb = new Button(ctx);
            kb.setText(TextUtils.isEmpty(sub[i]) ? mainDigit : (mainDigit + "  " + sub[i]));
            kb.setAllCaps(false);
            kb.setTextSize(17);
            kb.setTypeface(Typeface.DEFAULT_BOLD);
            kb.setTextColor(UiKit.TEXT_PRIMARY);
            kb.setBackground(UiKit.rippleRect(ctx, UiKit.BG_CARD_ALT, 0x4438BDF8, 12f, UiKit.BORDER_SUBTLE, 1f));
            kb.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) { dialBuffer.append(mainDigit); updateDialDisplay(); }
            });
            if (i == 10) {
                kb.setOnLongClickListener(new OnLongClickListener() {
                    @Override public boolean onLongClick(View v) { dialBuffer.append("+"); updateDialDisplay(); return true; }
                });
            }
            GridLayout.LayoutParams kp = new GridLayout.LayoutParams(GridLayout.spec(i / 3, 1f), GridLayout.spec(i % 3, 1f));
            kp.width = 0;
            kp.height = 0;
            kp.setMargins(UiKit.dp(ctx, 4), UiKit.dp(ctx, 4), UiKit.dp(ctx, 4), UiKit.dp(ctx, 4));
            grid.addView(kb, kp);
        }

        Button btnCall = UiKit.makeBtn(ctx, "📞  Call via Paired Phone", UiKit.ACCENT_GREEN, 0xFF34D399);
        btnCall.setTextSize(16);
        btnCall.setOnClickListener(new OnClickListener() {
            @Override public void onClick(View v) {
                String num = dialBuffer.toString().trim();
                if (TextUtils.isEmpty(num) && service != null) {
                    String last = service.getStore().getLastDialed();
                    if (!TextUtils.isEmpty(last)) { dialBuffer.append(last); updateDialDisplay(); return; }
                }
                if (!TextUtils.isEmpty(num) && service != null) service.dialNumber(num);
            }
        });
        LayoutParams callLp = new LayoutParams(-1, UiKit.dp(ctx, 50));
        callLp.topMargin = UiKit.dp(ctx, 6);
        rightCard.addView(btnCall, callLp);
    }

    public void refresh(HeadunitMasterService svc) {
        this.service = svc;
        UiKit.styleTabButtons(getContext(), tabBtns, currentTab);
        boolean t9Active = dialBuffer.length() > 0;
        etSearch.setVisibility(!t9Active && currentTab == TAB_CONTACTS ? VISIBLE : GONE);
        updateDialDisplay();
        refreshList();
    }

    private void updateDialDisplay() {
        String num = dialBuffer.toString();
        tvDialInput.setText(num);
        boolean t9Active = !TextUtils.isEmpty(num);
        etSearch.setVisibility(!t9Active && currentTab == TAB_CONTACTS ? VISIBLE : GONE);
        if (service != null) {
            if (t9Active) {
                List<PhoneStore.ContactItem> hits = service.getStore().searchContactsT9(num);
                tvT9Banner.setVisibility(VISIBLE);
                tvT9Banner.setText("T9 / Number Match (" + num + "): " + hits.size() + " found — tap left to call");
                refreshList();
                if (!hits.isEmpty()) {
                    PhoneStore.ContactItem first = hits.get(0);
                    tvMatchHint.setText("Match: " + first.name + " (" + first.number + ") — tap to fill");
                    tvMatchHint.setTag(first.number);
                    return;
                }
            } else {
                tvT9Banner.setVisibility(GONE);
                refreshList();
                String last = service.getStore().getLastDialed();
                if (!TextUtils.isEmpty(last)) {
                    String ln = service.getStore().resolveName(last);
                    tvMatchHint.setText("Last dialed: " + (ln != null ? ln + " · " + last : last) + " (tap Call to redial)");
                    tvMatchHint.setTag(last);
                    return;
                }
            }
        } else {
            tvT9Banner.setVisibility(GONE);
        }
        tvMatchHint.setText("");
        tvMatchHint.setTag(null);
    }

    private void refreshList() {
        displayedRows.clear();
        if (service != null) {
            String dial = dialBuffer.toString().trim();
            if (!TextUtils.isEmpty(dial)) {
                displayedRows.addAll(service.getStore().searchContactsT9(dial));
            } else if (currentTab == TAB_FAV) {
                displayedRows.addAll(service.getStore().getFavorites());
            } else if (currentTab == TAB_CONTACTS) {
                displayedRows.addAll(service.getStore().searchContacts(etSearch.getText().toString()));
            } else if (currentTab == TAB_RECENTS) {
                displayedRows.addAll(service.getStore().getRecents());
            }
        }
        adapter.notifyDataSetChanged();
    }

    private class RowAdapter extends BaseAdapter {
        @Override public int getCount() { return displayedRows.isEmpty() ? 1 : displayedRows.size(); }
        @Override public Object getItem(int pos) { return displayedRows.isEmpty() ? null : displayedRows.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override public View getView(final int pos, View conv, ViewGroup parent) {
            Context c = getContext();
            if (displayedRows.isEmpty()) {
                TextView empty = new TextView(c);
                empty.setTextColor(UiKit.TEXT_MUTED);
                empty.setTextSize(14);
                empty.setGravity(Gravity.CENTER);
                empty.setPadding(UiKit.dp(c, 20), UiKit.dp(c, 36), UiKit.dp(c, 20), UiKit.dp(c, 36));
                empty.setText(dialBuffer.length() > 0 ? ("No contact or number matching \"" + dialBuffer + "\"")
                        : (currentTab == TAB_FAV ? "No favorite contacts yet.\nOpen Contacts tab and tap ★ to pin."
                        : (currentTab == TAB_CONTACTS ? "No contacts synced yet.\nTap ↻ or open Settings -> Hardware & Phone Sync." : "No recent calls yet.\nTap ↻ to sync from paired phone.")));
                return empty;
            }
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(UiKit.dp(c, 12), UiKit.dp(c, 9), UiKit.dp(c, 12), UiKit.dp(c, 9));
            row.setBackground(UiKit.rippleRect(c, UiKit.BG_CARD, 0x3338BDF8, 12f, UiKit.BORDER_SUBTLE, 1f));
            Object obj = displayedRows.get(pos);
            if (obj instanceof PhoneStore.ContactItem) bindContactRow(row, (PhoneStore.ContactItem) obj, currentTab == TAB_FAV, pos);
            else if (obj instanceof PhoneStore.RecentItem) bindRecentRow(row, (PhoneStore.RecentItem) obj);
            return row;
        }

        private void bindContactRow(LinearLayout row, final PhoneStore.ContactItem item, final boolean isFavTab, final int favIdx) {
            Context c = getContext();
            TextView av = new TextView(c);
            av.setText(item.initials);
            av.setGravity(Gravity.CENTER);
            av.setTextColor(0xFFFFFFFF);
            av.setTypeface(Typeface.DEFAULT_BOLD);
            av.setTextSize(14);
            av.setBackground(UiKit.circle(c, item.badgeColor, 0, 0));
            LayoutParams avLp = new LayoutParams(UiKit.dp(c, 40), UiKit.dp(c, 40));
            avLp.rightMargin = UiKit.dp(c, 10);
            row.addView(av, avLp);

            LinearLayout col = new LinearLayout(c);
            col.setOrientation(VERTICAL);
            TextView t1 = new TextView(c);
            t1.setText(item.name);
            t1.setTextColor(UiKit.TEXT_PRIMARY);
            t1.setTextSize(14);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            t1.setSingleLine(true);
            col.addView(t1);
            TextView t2 = new TextView(c);
            t2.setText(item.number);
            t2.setTextColor(UiKit.TEXT_SECONDARY);
            t2.setTextSize(12);
            t2.setSingleLine(true);
            col.addView(t2);
            row.addView(col, new LayoutParams(0, -2, 1f));

            Button btnStar = new Button(c);
            boolean fav = service != null && service.getStore().isFavorite(item.number);
            btnStar.setText(isFavTab ? "✕" : (fav ? "★" : "☆"));
            btnStar.setTextSize(17);
            btnStar.setTextColor(isFavTab ? UiKit.ACCENT_RED : (fav ? UiKit.ACCENT_AMBER : UiKit.TEXT_MUTED));
            btnStar.setBackground(UiKit.rippleCircle(c, 0xFF1F2B3D, 0, 0));
            btnStar.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) {
                    if (service == null) return;
                    if (isFavTab) service.getStore().removeFavorite(favIdx);
                    else {
                        boolean added = service.getStore().toggleFavorite(item);
                        Toast.makeText(getContext(), added ? "Pinned: " + item.name : "Unpinned", Toast.LENGTH_SHORT).show();
                    }
                    refresh(service);
                }
            });
            LayoutParams stLp = new LayoutParams(UiKit.dp(c, 40), UiKit.dp(c, 40));
            stLp.rightMargin = UiKit.dp(c, 6);
            row.addView(btnStar, stLp);
            row.setOnClickListener(new OnClickListener() {
                @Override public void onClick(View v) { if (service != null) service.dialNumber(item.number); }
            });
        }

        private void bindRecentRow(LinearLayout row, final PhoneStore.RecentItem r) {
            Context c = getContext();
            TextView icon = new TextView(c);
            int colTint = r.callType == PhoneStore.TYPE_OUTGOING ? UiKit.ACCENT_CYAN
                    : (r.callType == PhoneStore.TYPE_MISSED ? UiKit.ACCENT_RED : UiKit.ACCENT_GREEN);
            icon.setText(r.callType == PhoneStore.TYPE_OUTGOING ? "↗" : "↙");
            icon.setTextColor(colTint);
            icon.setTextSize(17);
            icon.setGravity(Gravity.CENTER);
            icon.setBackground(UiKit.circle(c, 0xFF1F2B3D, colTint, 1f));
            LayoutParams icLp = new LayoutParams(UiKit.dp(c, 38), UiKit.dp(c, 38));
            icLp.rightMargin = UiKit.dp(c, 10);
            row.addView(icon, icLp);

            LinearLayout col = new LinearLayout(c);
            col.setOrientation(VERTICAL);
            TextView t1 = new TextView(c);
            t1.setText(r.name);
            t1.setTextColor(UiKit.TEXT_PRIMARY);
            t1.setTextSize(14);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            t1.setSingleLine(true);
            col.addView(t1);
            TextView t2 = new TextView(c);
            t2.setText((TextUtils.isEmpty(r.number) ? r.appSource : r.number + " · " + r.appSource) + " · " + timeFmt.format(new Date(r.timestampMs)));
            t2.setTextColor(UiKit.TEXT_SECONDARY);
            t2.setTextSize(11);
            t2.setSingleLine(true);
            col.addView(t2);
            row.addView(col, new LayoutParams(0, -2, 1f));

            if (!TextUtils.isEmpty(r.number) && !"10000000".equals(r.number)) {
                row.setOnClickListener(new OnClickListener() {
                    @Override public void onClick(View v) { if (service != null) service.dialNumber(r.number); }
                });
            }
        }
    }
}
