(function () {
    // ১. হাই-কোয়ালিটি বুস্টার মাইক ইঞ্জিন (Web Audio API)
    let micBoostGain = 3.0; // প্রয়োজনমতো 2.0 থেকে 4.5 এর মধ্যে সেট করুন
    let activeGainNode = null;

    const mediaDevices = window.wrappedJSObject?.navigator?.mediaDevices;
    if (mediaDevices && mediaDevices.getUserMedia) {
        const origGetUserMedia = mediaDevices.getUserMedia.bind(mediaDevices);

        const boostedGetUserMedia = function (constraints) {
            // মাইক ক্লিয়ার ও লাউড করার জন্য কনস্ট্রেইন্ট অপ্টিমাইজ করা
            const rawConstraints = {
                audio: constraints?.audio ? {
                    echoCancellation: true,
                    noiseSuppression: true,
                    autoGainControl: false, // কাস্টম বুস্টার ব্যবহারের জন্য অটো-গেইন অফ
                    channelCount: 1,
                    sampleRate: 48000
                } : false,
                video: constraints?.video || false
            };

            return origGetUserMedia(cloneInto(rawConstraints, window)).then((stream) => {
                if (!stream.getAudioTracks().length) return stream;

                const AudioCtx = window.wrappedJSObject.AudioContext || window.wrappedJSObject.webkitAudioContext;
                const ctx = new AudioCtx({ sampleRate: 48000 });
                const source = ctx.createMediaStreamSource(stream);

                // অপ্রয়োজনীয় লো-ফ্রিকোয়েন্সি নয়েজ কাটার জন্য High-pass filter
                const highPass = ctx.createBiquadFilter();
                highPass.type = "highpass";
                highPass.frequency.value = 85;

                // ভয়েস ক্লিয়ার করার জন্য Presence Boost (2.5kHz)
                const presence = ctx.createBiquadFilter();
                presence.type = "peaking";
                presence.frequency.value = 2500;
                presence.Q.value = 1.0;
                presence.gain.value = 4.5;

                // সাউন্ড বুস্টার (GainNode)
                const gainNode = ctx.createGain();
                gainNode.gain.value = micBoostGain;
                activeGainNode = gainNode;

                // সাউন্ড যেন না ফাটে সেজন্য Dynamics Compressor
                const compressor = ctx.createDynamicsCompressor();
                compressor.threshold.value = -18;
                compressor.knee.value = 12;
                compressor.ratio.value = 6;
                compressor.attack.value = 0.003;
                compressor.release.value = 0.15;

                const destination = ctx.createMediaStreamDestination();

                source.connect(highPass);
                highPass.connect(presence);
                presence.connect(gainNode);
                gainNode.connect(compressor);
                compressor.connect(destination);

                // মূল ভিডিও ট্র্যাক থাকলে সেটাও রাখা
                stream.getVideoTracks().forEach(t => destination.stream.addTrack(t));
                return destination.stream;
            });
        };

        exportFunction(boostedGetUserMedia, mediaDevices, { defineAs: "getUserMedia" });
    }

    // ২. Native অ্যাপের সাথে কানেকশন (ALL CALL / END / SPEAKER)
    const port = browser.runtime.connectNative("hasanCallApp");
    let speakerMuted = false;

    function clickMatchingButton(keywords) {
        const candidates = document.querySelectorAll('button, [role="button"], a[role="button"]');
        for (const el of candidates) {
            const label = (el.getAttribute("aria-label") || el.innerText || "").toLowerCase();
            if (keywords.some(k => label.includes(k))) {
                el.click();
                return true;
            }
        }
        return false;
    }

    function applySpeakerState() {
        document.querySelectorAll("audio, video").forEach(media => {
            media.muted = speakerMuted;
        });
    }

    // কল চলার সময় নতুন অডিও এলিমেন্ট এলে যেন মিউট স্টেট বজায় থাকে
    setInterval(applySpeakerState, 1000);

    port.onMessage.addListener((msg) => {
        if (!msg || !msg.action) return;

        if (msg.action === "JOIN_CALL") {
            // কল রিসিভ বা জয়েন করার সম্ভাব্য বাটনগুলো খোঁজা
            clickMatchingButton([
                "join call", "join", "answer", "audio call",
                "start a voice call", "কল করুন", "যোগ দিন"
            ]);
        } else if (msg.action === "END_CALL") {
            clickMatchingButton([
                "leave call", "end call", "hang up", "decline",
                "leave", "কল কেটে দিন", "ছেড়ে দিন"
            ]);
        } else if (msg.action === "TOGGLE_SPEAKER") {
            speakerMuted = !!msg.muted;
            applySpeakerState();
        } else if (msg.action === "SET_GAIN" && activeGainNode) {
            micBoostGain = Number(msg.gain) || 3.0;
            activeGainNode.gain.value = micBoostGain;
        }
    });
})();
