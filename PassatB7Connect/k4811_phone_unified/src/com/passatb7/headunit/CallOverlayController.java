package com.passatb7.headunit;

import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Floating dark-glass VW call modal replacing stock tiny 446x120 BT popup.
 * Displays app source (e.g. Messenger / WhatsApp / Phone), avatar monogram,
 * large caller name, live timer, Answer/Decline/End, Mic Mute, Car/Phone Audio, and DTMF keypad.
 */
public class CallOverlayController {
    public interface Actions {
        void onAnswer();
        void onHangup();
        void onToggleMute();
        void onToggleAudio();
        void onSendDtmf(char digit);
    }

    private final Context ctx;
    private final WindowManager wm;
    private final PhoneStore store;
    private final Actions actions;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private View rootView;
    private WindowManager.LayoutParams lp;
    private TextView tvAppBadge;
    private TextView tvAvatar;
    private TextView tvName;
    private TextView tvSub;
    private TextView tvTimer;
    private Button btnAnswer;
    private Button btnHangup;
    private Button btnAudio;
    private Button btnMute;
    private Button btnKeypad;
    private LinearLayout activeControlsRow;
    private LinearLayout incomingControlsRow;
    private GridLayout dtmfGrid;

    private long activeStartElapsed = 0L;
    private int currentState = HeadunitMasterService.STATE_IDLE;
    private boolean showingDtmf = false;

    private final Runnable timerTick = new Runnable() {
        @Override
        public void run() {
            if (rootView != null && currentState == HeadunitMasterService.STATE_ACTIVE && activeStartElapsed > 0L) {
                long sec = (SystemClock.elapsedRealtime() - activeStartElapsed) / 1000L;
                tvTimer.setText(String.format("%02d:%02d", sec / 60L, sec % 60L));
                handler.postDelayed(this, 1000L);
            }
        }
    };

    public CallOverlayController(Context context, PhoneStore store, Actions actions) {
        this.ctx = context.getApplicationContext();
        this.store = store;
        this.actions = actions;
        this.wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
    }

    public boolean isShowing() {
        return rootView != null;
    }

    public void showOrUpdate(int state, String callerName, String number, String appSource,
                             boolean phoneAudio, boolean micMuted) {
        if (!Settings.canDrawOverlays(ctx)) return;
        this.currentState = state;
        if (rootView == null) {
            buildAndAttach();
        }
        bindData(state, callerName, number, appSource, phoneAudio, micMuted);
    }

    public void hide() {
        handler.removeCallbacks(timerTick);
        activeStartElapsed = 0L;
        showingDtmf = false;
        currentState = HeadunitMasterService.STATE_IDLE;
        if (rootView != null) {
            try {
                wm.removeViewImmediate(rootView);
            } catch (Throwable ignored) {}
            rootView = null;
        }
    }

    private void buildAndAttach() {
        int cardW = UiKit.dp(ctx, 520);
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(UiKit.dp(ctx, 20), UiKit.dp(ctx, 16), UiKit.dp(ctx, 20), UiKit.dp(ctx, 18));
        card.setBackground(UiKit.roundRect(ctx, 0xF2101722, 18f, 0xFF334E73, 1.5f));
        card.setElevation(UiKit.dp(ctx, 14));

        // Top drag handle + app badge + timer
        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(topRow, new LinearLayout.LayoutParams(-1, -2));

        tvAppBadge = new TextView(ctx);
        tvAppBadge.setTextSize(12);
        tvAppBadge.setTypeface(Typeface.DEFAULT_BOLD);
        tvAppBadge.setTextColor(0xFFFFFFFF);
        tvAppBadge.setPadding(UiKit.dp(ctx, 10), UiKit.dp(ctx, 4), UiKit.dp(ctx, 10), UiKit.dp(ctx, 4));
        topRow.addView(tvAppBadge);

        View spacer = new View(ctx);
        topRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        tvTimer = new TextView(ctx);
        tvTimer.setTextSize(14);
        tvTimer.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvTimer.setTextColor(UiKit.ACCENT_CYAN);
        topRow.addView(tvTimer);

        Button btnExpand = new Button(ctx);
        btnExpand.setText("↗");
        btnExpand.setTextSize(15);
        btnExpand.setTextColor(UiKit.TEXT_SECONDARY);
        btnExpand.setPadding(UiKit.dp(ctx, 10), 0, UiKit.dp(ctx, 10), 0);
        btnExpand.setBackground(UiKit.rippleRect(ctx, 0xFF1A2535, 0x44FFFFFF, 10f, 0, 0));
        LinearLayout.LayoutParams expLp = new LinearLayout.LayoutParams(UiKit.dp(ctx, 38), UiKit.dp(ctx, 32));
        expLp.leftMargin = UiKit.dp(ctx, 10);
        btnExpand.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(ctx, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                ctx.startActivity(i);
            }
        });
        topRow.addView(btnExpand, expLp);

        // Middle Caller Identity Row
        LinearLayout midRow = new LinearLayout(ctx);
        midRow.setOrientation(LinearLayout.HORIZONTAL);
        midRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams midLp = new LinearLayout.LayoutParams(-1, -2);
        midLp.topMargin = UiKit.dp(ctx, 14);
        midLp.bottomMargin = UiKit.dp(ctx, 16);
        card.addView(midRow, midLp);

        tvAvatar = new TextView(ctx);
        tvAvatar.setGravity(Gravity.CENTER);
        tvAvatar.setTextColor(0xFFFFFFFF);
        tvAvatar.setTextSize(22);
        tvAvatar.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(UiKit.dp(ctx, 64), UiKit.dp(ctx, 64));
        avLp.rightMargin = UiKit.dp(ctx, 16);
        midRow.addView(tvAvatar, avLp);

        LinearLayout infoCol = new LinearLayout(ctx);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        midRow.addView(infoCol, new LinearLayout.LayoutParams(0, -2, 1f));

        tvName = new TextView(ctx);
        tvName.setTextSize(23);
        tvName.setTypeface(Typeface.DEFAULT_BOLD);
        tvName.setTextColor(UiKit.TEXT_PRIMARY);
        tvName.setSingleLine(true);
        tvName.setEllipsize(TextUtils.TruncateAt.END);
        infoCol.addView(tvName);

        tvSub = new TextView(ctx);
        tvSub.setTextSize(15);
        tvSub.setTextColor(UiKit.TEXT_SECONDARY);
        tvSub.setSingleLine(true);
        tvSub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
        subLp.topMargin = UiKit.dp(ctx, 4);
        infoCol.addView(tvSub, subLp);

        // Incoming controls row (Answer + Decline)
        incomingControlsRow = new LinearLayout(ctx);
        incomingControlsRow.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(incomingControlsRow, new LinearLayout.LayoutParams(-1, UiKit.dp(ctx, 56)));

        btnAnswer = makePillBtn("Answer", UiKit.ACCENT_GREEN, 0xFF34D399);
        btnAnswer.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { actions.onAnswer(); }
        });
        LinearLayout.LayoutParams ansLp = new LinearLayout.LayoutParams(0, -1, 1f);
        ansLp.rightMargin = UiKit.dp(ctx, 12);
        incomingControlsRow.addView(btnAnswer, ansLp);

        Button btnDecline = makePillBtn("Decline", UiKit.ACCENT_RED, 0xFFF87171);
        btnDecline.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { actions.onHangup(); }
        });
        incomingControlsRow.addView(btnDecline, new LinearLayout.LayoutParams(0, -1, 1f));

        // Active / Outgoing controls row
        activeControlsRow = new LinearLayout(ctx);
        activeControlsRow.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(activeControlsRow, new LinearLayout.LayoutParams(-1, UiKit.dp(ctx, 52)));

        btnAudio = makePillBtn("Audio: Car", 0xFF1E293B, UiKit.BORDER_SUBTLE);
        btnAudio.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { actions.onToggleAudio(); }
        });
        LinearLayout.LayoutParams a1 = new LinearLayout.LayoutParams(0, -1, 1f);
        a1.rightMargin = UiKit.dp(ctx, 8);
        activeControlsRow.addView(btnAudio, a1);

        btnMute = makePillBtn("Mute", 0xFF1E293B, UiKit.BORDER_SUBTLE);
        btnMute.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { actions.onToggleMute(); }
        });
        LinearLayout.LayoutParams a2 = new LinearLayout.LayoutParams(0, -1, 0.85f);
        a2.rightMargin = UiKit.dp(ctx, 8);
        activeControlsRow.addView(btnMute, a2);

        btnKeypad = makePillBtn("Keypad", 0xFF1E293B, UiKit.BORDER_SUBTLE);
        btnKeypad.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showingDtmf = !showingDtmf;
                dtmfGrid.setVisibility(showingDtmf ? View.VISIBLE : View.GONE);
            }
        });
        LinearLayout.LayoutParams a3 = new LinearLayout.LayoutParams(0, -1, 0.85f);
        a3.rightMargin = UiKit.dp(ctx, 8);
        activeControlsRow.addView(btnKeypad, a3);

        btnHangup = makePillBtn("End", UiKit.ACCENT_RED, 0xFFF87171);
        btnHangup.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { actions.onHangup(); }
        });
        activeControlsRow.addView(btnHangup, new LinearLayout.LayoutParams(0, -1, 0.9f));

        // Optional collapsible DTMF keypad
        dtmfGrid = new GridLayout(ctx);
        dtmfGrid.setColumnCount(4);
        dtmfGrid.setVisibility(View.GONE);
        LinearLayout.LayoutParams dtmfLp = new LinearLayout.LayoutParams(-1, -2);
        dtmfLp.topMargin = UiKit.dp(ctx, 12);
        String[] keys = {"1", "2", "3", "*", "4", "5", "6", "0", "7", "8", "9", "#"};
        for (final String k : keys) {
            Button b = makePillBtn(k, 0xFF182230, UiKit.BORDER_SUBTLE);
            b.setTextSize(17);
            GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
            glp.width = UiKit.dp(ctx, 114);
            glp.height = UiKit.dp(ctx, 44);
            glp.setMargins(UiKit.dp(ctx, 3), UiKit.dp(ctx, 3), UiKit.dp(ctx, 3), UiKit.dp(ctx, 3));
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { actions.onSendDtmf(k.charAt(0)); }
            });
            dtmfGrid.addView(b, glp);
        }
        card.addView(dtmfGrid, dtmfLp);

        int winType = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(
                cardW,
                WindowManager.LayoutParams.WRAP_CONTENT,
                winType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        int defX = Math.max(20, (ctx.getResources().getDisplayMetrics().widthPixels - cardW) / 2);
        int defY = UiKit.dp(ctx, 76);
        lp.x = store.getOverlayX(defX);
        lp.y = store.getOverlayY(defY);

        attachDragListener(card);
        rootView = card;
        wm.addView(rootView, lp);
    }

    private void bindData(int state, String callerName, String number, String appSource,
                          boolean phoneAudio, boolean micMuted) {
        String source = TextUtils.isEmpty(appSource) ? "Bluetooth Call" : appSource;
        String badgeLabel;
        if (state == HeadunitMasterService.STATE_INCOMING) {
            badgeLabel = source.toUpperCase() + " · INCOMING";
        } else if (state == HeadunitMasterService.STATE_OUTGOING) {
            badgeLabel = source.toUpperCase() + " · DIALING";
        } else {
            badgeLabel = source.toUpperCase() + " · ACTIVE";
        }
        tvAppBadge.setText(badgeLabel);
        int badgeColor = UiKit.resolveAppBadgeColor(source);
        tvAppBadge.setBackground(UiKit.roundRect(ctx, badgeColor, 8f, 0, 0));

        boolean voipPlaceholder = "10000000".equals(number);
        String displayTitle;
        if (!TextUtils.isEmpty(callerName)) {
            displayTitle = callerName;
        } else if (!TextUtils.isEmpty(number) && !voipPlaceholder) {
            displayTitle = number;
        } else if (!"Bluetooth Call".equalsIgnoreCase(source) && !"Phone".equalsIgnoreCase(source)) {
            displayTitle = source + " Call";
        } else {
            displayTitle = "VoIP / Private Caller";
        }
        tvName.setText(displayTitle);
        tvAvatar.setText(PhoneStore.computeInitials(displayTitle));
        tvAvatar.setBackground(UiKit.circle(ctx, badgeColor, 0x66FFFFFF, 2f));

        if (!TextUtils.isEmpty(number) && !voipPlaceholder && !number.equals(displayTitle)) {
            tvSub.setText(number);
        } else if (voipPlaceholder) {
            tvSub.setText("VoIP HFP Audio Channel");
        } else {
            tvSub.setText(state == HeadunitMasterService.STATE_INCOMING ? "Tap Answer to speak hands-free" : "Connected via paired phone");
        }

        if (state == HeadunitMasterService.STATE_INCOMING) {
            incomingControlsRow.setVisibility(View.VISIBLE);
            activeControlsRow.setVisibility(View.GONE);
            dtmfGrid.setVisibility(View.GONE);
            showingDtmf = false;
            tvTimer.setText("RINGING");
            tvTimer.setTextColor(UiKit.ACCENT_GREEN);
            handler.removeCallbacks(timerTick);
        } else {
            incomingControlsRow.setVisibility(View.GONE);
            activeControlsRow.setVisibility(View.VISIBLE);
            btnAudio.setText(phoneAudio ? "Audio: Phone" : "Audio: Car");
            btnAudio.setBackground(UiKit.rippleRect(ctx, phoneAudio ? 0xFF7C2D12 : 0xFF1E293B, 0x44FFFFFF, 12f,
                    phoneAudio ? UiKit.ACCENT_AMBER : UiKit.BORDER_SUBTLE, 1f));
            btnMute.setText(micMuted ? "Muted" : "Mute");
            btnMute.setBackground(UiKit.rippleRect(ctx, micMuted ? 0xFF7F1D1D : 0xFF1E293B, 0x44FFFFFF, 12f,
                    micMuted ? UiKit.ACCENT_RED : UiKit.BORDER_SUBTLE, 1f));
            if (state == HeadunitMasterService.STATE_ACTIVE) {
                if (activeStartElapsed == 0L) activeStartElapsed = SystemClock.elapsedRealtime();
                tvTimer.setTextColor(UiKit.ACCENT_CYAN);
                handler.removeCallbacks(timerTick);
                handler.post(timerTick);
            } else {
                activeStartElapsed = 0L;
                handler.removeCallbacks(timerTick);
                tvTimer.setText("DIALING");
                tvTimer.setTextColor(UiKit.ACCENT_AMBER);
            }
        }
        try {
            wm.updateViewLayout(rootView, lp);
        } catch (Throwable ignored) {}
    }

    private Button makePillBtn(String label, int fillColor, int strokeColor) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(0xFFFFFFFF);
        b.setBackground(UiKit.rippleRect(ctx, fillColor, 0x55FFFFFF, 12f, strokeColor, 1f));
        return b;
    }

    private void attachDragListener(View target) {
        target.setOnTouchListener(new View.OnTouchListener() {
            private int initX, initY;
            private float touchX, touchY;
            private boolean dragged;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = lp.x;
                        initY = lp.y;
                        touchX = e.getRawX();
                        touchY = e.getRawY();
                        dragged = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - touchX;
                        float dy = e.getRawY() - touchY;
                        if (Math.abs(dx) > 6 || Math.abs(dy) > 6) dragged = true;
                        if (dragged) {
                            lp.x = initX + Math.round(dx);
                            lp.y = initY + Math.round(dy);
                            try { wm.updateViewLayout(rootView, lp); } catch (Throwable ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (dragged) {
                            store.saveOverlayPos(lp.x, lp.y);
                        }
                        return dragged;
                }
                return false;
            }
        });
    }
}
