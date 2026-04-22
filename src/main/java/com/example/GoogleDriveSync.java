package com.example;

import com.google.api.client.auth.oauth2.Credential;
import com.google.api.client.extensions.java6.auth.oauth2.AuthorizationCodeInstalledApp;
import com.google.api.client.extensions.jetty.auth.oauth2.LocalServerReceiver;
import com.google.api.client.googleapis.auth.oauth2.GoogleAuthorizationCodeFlow;
import com.google.api.client.googleapis.auth.oauth2.GoogleClientSecrets;
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.JsonFactory;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.services.drive.Drive;
import com.google.api.services.drive.DriveScopes;
import com.google.api.services.drive.model.File;
import com.google.api.services.drive.model.FileList;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.security.GeneralSecurityException;
import java.util.Collections;
import java.util.List;

public class GoogleDriveSync {
    private static final String APPLICATION_NAME = "Google Drive to Local Sync";
    private static final JsonFactory JSON_FACTORY = GsonFactory.getDefaultInstance();
    private static final String TOKENS_DIRECTORY_PATH = "tokens";

    /**
     * Global instance of the scopes required by this quickstart.
     * If modifying these scopes, delete your previously saved tokens/ folder.
     */
    private static final List<String> SCOPES = Collections.singletonList(DriveScopes.DRIVE_READONLY);
    private static final String CREDENTIALS_FILE_PATH = "/credentials.json";

    /**
     * Creates an authorized Credential object.
     * @param HTTP_TRANSPORT The network HTTP Transport.
     * @return An authorized Credential object.
     * @throws IOException If the credentials.json file cannot be found.
     */
    private static Credential getCredentials(final NetHttpTransport HTTP_TRANSPORT) throws IOException {
        // Load client secrets.
        InputStream in = GoogleDriveSync.class.getResourceAsStream(CREDENTIALS_FILE_PATH);
        if (in == null) {
            throw new FileNotFoundException("Resource not found: " + CREDENTIALS_FILE_PATH);
        }
        GoogleClientSecrets clientSecrets = GoogleClientSecrets.load(JSON_FACTORY, new InputStreamReader(in));

        // Build flow and trigger user authorization request.
        GoogleAuthorizationCodeFlow flow = new GoogleAuthorizationCodeFlow.Builder(
                HTTP_TRANSPORT, JSON_FACTORY, clientSecrets, SCOPES)
                .setDataStoreFactory(new com.google.api.client.util.store.FileDataStoreFactory(new java.io.File(TOKENS_DIRECTORY_PATH)))
                .setAccessType("offline")
                .build();
        LocalServerReceiver receiver = new LocalServerReceiver.Builder().setPort(8888).build();
        return new AuthorizationCodeInstalledApp(flow, receiver).authorize("user");
    }

    public static void main(String... args) throws IOException, GeneralSecurityException {
        // Build a new authorized API client service.
        final NetHttpTransport HTTP_TRANSPORT = GoogleNetHttpTransport.newTrustedTransport();
        Drive service = new Drive.Builder(HTTP_TRANSPORT, JSON_FACTORY, getCredentials(HTTP_TRANSPORT))
                .setApplicationName(APPLICATION_NAME)
                .build();

        String pageToken = null;
        do {
            FileList result = service.files().list()
                    .setPageSize(100)
                    .setFields("nextPageToken, files(id, name, mimeType)")
                    .setPageToken(pageToken)
                    .execute();
            List<File> files = result.getFiles();
            if (files == null || files.isEmpty()) {
                System.out.println("No files found on this page.");
            } else {
                System.out.println("Files:");
                for (File file : files) {
                    System.out.printf("%s (%s) - %s\n", file.getName(), file.getId(), file.getMimeType());
                    downloadFile(service, file);
                }
            }
            pageToken = result.getNextPageToken();
        } while (pageToken != null);

        // Sync to git
        syncToGit();
    }

    private static void downloadFile(Drive service, File file) throws IOException {
        java.io.File downloadDir = new java.io.File("downloads");
        if (!downloadDir.exists()) {
            downloadDir.mkdir();
        }

        String fileName = file.getName();
        String fileId = file.getId();
        String mimeType = file.getMimeType();

        System.out.println("Downloading file: " + fileName);
        try (FileOutputStream outputStream = new FileOutputStream(new java.io.File(downloadDir, fileName))) {
            if (mimeType.startsWith("application/vnd.google-apps.")) {
                // Export Google Workspace documents
                String exportMimeType = getExportMimeType(mimeType);
                if (exportMimeType != null) {
                    service.files().export(fileId, exportMimeType).executeMediaAndDownloadTo(outputStream);
                    System.out.println("Exported and downloaded successfully.");
                } else {
                    System.out.println("Skipping Google Workspace document: no suitable export format found.");
                }
            } else {
                // Download standard files
                service.files().get(fileId).executeMediaAndDownloadTo(outputStream);
                System.out.println("File downloaded successfully.");
            }
        } catch (Exception e) {
            System.err.println("Failed to download file " + fileName + ": " + e.getMessage());
        }
    }

    private static String getExportMimeType(String googleMimeType) {
        switch (googleMimeType) {
            case "application/vnd.google-apps.document":
                return "application/pdf";
            case "application/vnd.google-apps.spreadsheet":
                return "application/x-vnd.oasis.opendocument.spreadsheet";
            case "application/vnd.google-apps.presentation":
                return "application/pdf";
            default:
                return null;
        }
    }

    private static void syncToGit() {
        System.out.println("Syncing downloads to git repository...");
        try {
            executeCommand("git", "add", "downloads/");

            // Check if there are any changes to commit
            if (!hasChangesToCommit()) {
                System.out.println("No new changes to commit.");
                return;
            }

            executeCommand("git", "commit", "-m", "Auto-sync from Google Drive");
            executeCommand("git", "push");
            System.out.println("Git sync completed successfully.");
        } catch (Exception e) {
            System.err.println("Error during git sync: " + e.getMessage());
        }
    }

    private static boolean hasChangesToCommit() throws IOException, InterruptedException {
        ProcessBuilder processBuilder = new ProcessBuilder("git", "status", "--porcelain");
        processBuilder.redirectErrorStream(true);
        Process process = processBuilder.start();

        boolean hasChanges = false;
        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.trim().isEmpty()) {
                    hasChanges = true;
                }
            }
        }
        process.waitFor();
        return hasChanges;
    }

    private static void executeCommand(String... command) throws IOException, InterruptedException {
        ProcessBuilder processBuilder = new ProcessBuilder(command);
        processBuilder.redirectErrorStream(true);
        Process process = processBuilder.start();

        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                System.out.println(line);
            }
        }

        int exitCode = process.waitFor();
        if (exitCode != 0) {
            throw new RuntimeException("Command execution failed with exit code: " + exitCode);
        }
    }
}
