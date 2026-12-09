package vn.unicom.thi360.ai.domain;

import java.util.Arrays;

public sealed interface ModelRequest
        permits ModelRequest.TextPrompt, ModelRequest.ImagePrompt, ModelRequest.AudioTranscription {

    record TextPrompt(String systemPrompt, String userPrompt) implements ModelRequest {
    }

    record ImagePrompt(String systemPrompt, String userPrompt, byte[] imageBytes, String mimeType)
            implements ModelRequest {
        public ImagePrompt {
            imageBytes = imageBytes == null ? new byte[0] : Arrays.copyOf(imageBytes, imageBytes.length);
        }

        @Override
        public byte[] imageBytes() {
            return Arrays.copyOf(imageBytes, imageBytes.length);
        }
    }

    record AudioTranscription(byte[] audioBytes, String mimeType, String fileName) implements ModelRequest {
        public AudioTranscription {
            audioBytes = audioBytes == null ? new byte[0] : Arrays.copyOf(audioBytes, audioBytes.length);
        }

        @Override
        public byte[] audioBytes() {
            return Arrays.copyOf(audioBytes, audioBytes.length);
        }
    }
}
