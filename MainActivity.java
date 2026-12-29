// ১. অ্যাপ চালু হওয়ার সময় onCreate()-এ মাইক্রোফোন পারমিশন চেক করুন
private void requestAudioPermissions() {
    String[] permissions = {
        Manifest.permission.RECORD_AUDIO,
        Manifest.permission.MODIFY_AUDIO_SETTINGS,
        Manifest.permission.CAMERA
    };
    List<String> list = new ArrayList<>();
    for (String p : permissions) {
        if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
            list.add(p);
        }
    }
    if (!list.isEmpty()) {
        ActivityCompat.requestPermissions(this, list.toArray(new String[0]), 101);
    }
}

// ২. আপনার ৪টি বক্সের প্রতিটির WebView এবং তার প্যারেন্ট FrameLayout এখানে পাস করুন
private void setupBoxWebView(WebView webView, FrameLayout boxContainer) {
    WebSettings settings = webView.getSettings();
    settings.setJavaScriptEnabled(true);
    settings.setDomStorageEnabled(true);
    settings.setMediaPlaybackRequiresUserGesture(false);
    settings.setJavaScriptCanOpenWindowsAutomatically(true);
    settings.setSupportMultipleWindows(true);

    // Desktop User-Agent দিলে মেসেঞ্জার বাইরের অ্যাপে রিডাইরেক্ট করবে না
    settings.setUserAgentString(
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    );

    // বাইরের মেসেঞ্জার অ্যাপ বা ব্রাউজার ওপেন হওয়া আটকাবে
    webView.setWebViewClient(new WebViewClient() {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            String url = request.getUrl().toString();
            if (url.startsWith("http://") || url.startsWith("https://")) {
                return false; // বক্সের ভেতরেই লোড হবে
            }
            // intent:// বা fb-messenger:// ব্লক করবে যাতে আলাদা অ্যাপ না খোলে
            return true;
        }
    });

    // মাইক্রোফোন পারমিশন গ্র্যান্ট করবে এবং কল পপ-আপ বক্সের ভেতরেই রাখবে
    webView.setWebChromeClient(new WebChromeClient() {
        @Override
        public void onPermissionRequest(final PermissionRequest request) {
            runOnUiThread(() -> request.grant(request.getResources()));
        }

        @Override
        public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
            // আলাদা স্ক্রিন না খুলে এই বক্সের (boxContainer) ভেতরেই নতুন WebView ওভারলে হিসেবে কল চালু করবে
            WebView callWebView = new WebView(view.getContext());
            WebSettings callSettings = callWebView.getSettings();
            callSettings.setJavaScriptEnabled(true);
            callSettings.setDomStorageEnabled(true);
            callSettings.setMediaPlaybackRequiresUserGesture(false);
            callSettings.setUserAgentString(settings.getUserAgentString());

            callWebView.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                    String url = r.getUrl().toString();
                    return !(url.startsWith("http://") || url.startsWith("https://"));
                }
            });

            callWebView.setWebChromeClient(new WebChromeClient() {
                @Override
                public void onPermissionRequest(final PermissionRequest req) {
                    runOnUiThread(() -> req.grant(req.getResources()));
                }

                @Override
                public void onCloseWindow(WebView window) {
                    // কল শেষ হলে বক্স থেকে কল স্ক্রিন সরিয়ে আগের চ্যাট দেখাবে
                    boxContainer.removeView(window);
                    window.destroy();
                }
            });

            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            );
            boxContainer.addView(callWebView, params);

            WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
            transport.setWebView(callWebView);
            resultMsg.sendToTarget();
            return true;
        }
    });
}
