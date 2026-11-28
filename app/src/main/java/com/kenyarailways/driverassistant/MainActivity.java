package com.kenyarailways.driverassistant;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.net.Uri;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.EditText;
import android.widget.Button;
import android.widget.Toast;

public class MainActivity extends Activity {

    EditText soNumber, locomotiveNumber;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(30, 40, 30, 30);
        layout.setBackgroundColor(Color.WHITE);

        TextView title = new TextView(this);
        title.setText("RAILWAY DRIVER ASSISTANT");
        title.setTextSize(23);
        title.setTextColor(Color.BLACK);
        title.setGravity(Gravity.CENTER);
        layout.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Journey Registration");
        subtitle.setTextSize(18);
        subtitle.setTextColor(Color.DKGRAY);
        subtitle.setPadding(0, 35, 0, 15);
        layout.addView(subtitle);

        soNumber = new EditText(this);
        soNumber.setHint("Enter SO Number");
        soNumber.setInputType(2);
        layout.addView(soNumber);

        locomotiveNumber = new EditText(this);
        locomotiveNumber.setHint("Enter Locomotive Number");
        layout.addView(locomotiveNumber);

        Button startButton = new Button(this);
        startButton.setText("START JOURNEY");
        layout.addView(startButton);

        Button translogicButton = new Button(this);
        translogicButton.setText("OPEN TRANSLOGIC");
        layout.addView(translogicButton);

        startButton.setOnClickListener(v -> {
            String so = soNumber.getText().toString().trim();
            String loco = locomotiveNumber.getText().toString().trim();

            if (so.isEmpty() || loco.isEmpty()) {
                Toast.makeText(this,
                        "Enter SO number and locomotive number",
                        Toast.LENGTH_LONG).show();
            } else {
                Toast.makeText(this,
                        "Journey details saved",
                        Toast.LENGTH_LONG).show();
            }
        });

        translogicButton.setOnClickListener(v -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://translogic.kenyarailways.co.ke"));
                startActivity(intent);
            } catch (Exception e) {
                Toast.makeText(this,
                        "Unable to open Translogic",
                        Toast.LENGTH_LONG).show();
            }
        });

        setContentView(layout);
    }
}
