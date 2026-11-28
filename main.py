from machine import Pin
import time
led = Pin("LED", Pin.OUT)
for _ in range(5):
    led.value(1)
    time.sleep(0.3)
    led.value(0)
    time.sleep(0.3)
    
import time
from machine import Pin, UART
import output
# =========================
# LED
# =========================

led = Pin("LED", Pin.OUT)
led.off()

# =========================
# BLUETOOTH (HC-05)
# =========================


bluetooth = UART(
    1,
    baudrate=9600,
    tx=Pin(8),
    rx=Pin(9)
)

print("Bluetooth ready!")
print("Waiting for commands...")

# =========================
# MAIN LOOP
# =========================

while True:

    if bluetooth.any():

        data = bluetooth.read()
        print("GOT:", data)
        led.on()  # force the onboard LED on when data arrives

        if data:

            try:
                message = data.decode("utf-8")
            except UnicodeError:
                print("Received invalid text")
                time.sleep_ms(20)
                continue

            print("Received:", message)

            # Process each received character
            for letter in message:

                # Ignore terminal newline characters
                if letter in "\r\n":
                    continue

                print("SIGN:", letter)
                output.output_character(letter)

            # Flash LED
            led.on()
            time.sleep(0.2)
            led.off()

    time.sleep_ms(20)
