package forecast;

import java.util.List;

public interface ForecastModel {
    /**
     * Produce 'horizon' forecasts given historical series.
     * history: non-null list of doubles (most recent last)
     */
    List<Double> forecast(List<Double> history, int horizon);
    String name();
}
package forecast;

import java.util.ArrayList;
import java.util.List;

public class MovingAverageModel implements ForecastModel {
    private final int window;

    public MovingAverageModel(int window) {
        if (window <= 0) throw new IllegalArgumentException("window>0");
        this.window = window;
    }

    @Override
    public List<Double> forecast(List<Double> history, int horizon) {
        int n = history.size();
        List<Double> out = new ArrayList<>();
        if (n == 0) {
            for (int i = 0; i < horizon; i++) out.add(0.0);
            return out;
        }

        // compute last window average (if not enough points, average all)
        int start = Math.max(0, n - window);
        double sum = 0;
        for (int i = start; i < n; i++) sum += history.get(i);
        double avg = sum / (n - start);

        // naive forecast: repeat avg for horizon
        for (int i = 0; i < horizon; i++) out.add(avg);
        return out;
    }

    @Override
    public String name() {
        return "MovingAverage(window=" + window + ")";
    }
}
package forecast;

import java.util.ArrayList;
import java.util.List;

public class ExponentialSmoothingModel implements ForecastModel {
    private final double alpha; // smoothing factor 0..1

    public ExponentialSmoothingModel(double alpha) {
        if (alpha <= 0 || alpha > 1) throw new IllegalArgumentException("alpha in (0,1]");
        this.alpha = alpha;
    }

    @Override
    public List<Double> forecast(List<Double> history, int horizon) {
        List<Double> out = new ArrayList<>();
        int n = history.size();
        if (n == 0) {
            for (int i = 0; i < horizon; i++) out.add(0.0);
            return out;
        }

        // init with first observation
        double s = history.get(0);
        for (int i = 1; i < n; i++) {
            s = alpha * history.get(i) + (1 - alpha) * s;
        }
        // naive forecast: future = last smoothed value
        for (int i = 0; i < horizon; i++) out.add(s);
        return out;
    }

    @Override
    public String name() {
        return "ExpSmoothing(alpha=" + alpha + ")";
    }
}
package forecast;

import java.util.ArrayList;
import java.util.List;

/**
 * Simple linear regression on time index t=0..n-1 predicting sales.
 * Forecast: extend line forward.
 */
public class LinearRegressionModel implements ForecastModel {

    @Override
    public List<Double> forecast(List<Double> history, int horizon) {
        int n = history.size();
        List<Double> out = new ArrayList<>();
        if (n == 0) {
            for (int i = 0; i < horizon; i++) out.add(0.0);
            return out;
        }
        if (n == 1) {
            double v = history.get(0);
            for (int i = 0; i < horizon; i++) out.add(v);
            return out;
        }

        // compute slope and intercept with ordinary least squares
        double sumT = 0, sumY = 0, sumTT = 0, sumTY = 0;
        for (int t = 0; t < n; t++) {
            double y = history.get(t);
            sumT += t;
            sumY += y;
            sumTT += t * t;
            sumTY += t * y;
        }
        double denom = n * sumTT - sumT * sumT;
        double slope = (n * sumTY - sumT * sumY) / denom;
        double intercept = (sumY - slope * sumT) / n;

        for (int i = 0; i < horizon; i++) {
            int t = n + i; // next time indices
            out.add(intercept + slope * t);
        }
        return out;
    }

    @Override
    public String name() {
        return "LinearRegression";
    }
}
package forecast;

import java.io.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Very small CSV loader expecting header and columns: date,sales
 * date as string (ignored except for preserving order), sales a double or int.
 */
public class CSVLoader {
    public static class SeriesPoint {
        public final String date;
        public final double value;
        public SeriesPoint(String date, double value) { this.date = date; this.value = value; }
    }

    public static List<SeriesPoint> loadFromFile(String path) throws IOException {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            return parse(br);
        }
    }

    public static List<SeriesPoint> parse(Reader reader) throws IOException {
        List<SeriesPoint> list = new ArrayList<>();
        BufferedReader br = (reader instanceof BufferedReader) ? (BufferedReader) reader : new BufferedReader(reader);
        String line = br.readLine(); // header
        if (line == null) return list;
        while ((line = br.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty()) continue;
            String[] parts = line.split(",");
            if (parts.length < 2) continue;
            String date = parts[0].trim();
            double v;
            try {
                v = Double.parseDouble(parts[1].trim());
            } catch (NumberFormatException e) {
                v = 0.0;
            }
            list.add(new SeriesPoint(date, v));
        }
        return list;
    }

    public static List<Double> asValues(List<SeriesPoint> pts) {
        List<Double> vals = new ArrayList<>();
        for (SeriesPoint p : pts) vals.add(p.value);
        return vals;
    }
}
package forecast;

import java.util.List;

/**
 * Simple evaluation metric: MAPE (Mean Absolute Percentage Error).
 */
public class Metrics {
    public static double mape(List<Double> actual, List<Double> forecast) {
        int n = Math.min(actual.size(), forecast.size());
        if (n == 0) return Double.NaN;
        double sumPct = 0;
        int count = 0;
        for (int i = 0; i < n; i++) {
            double a = actual.get(i);
            double f = forecast.get(i);
            if (a == 0) continue; // skip zero actuals to avoid div0; alternatively treat differently
            sumPct += Math.abs((a - f) / a);
            count++;
        }
        if (count == 0) return Double.NaN;
        return (sumPct / count) * 100.0;
    }
}
package forecast;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

/**
 * Demo application:
 * - Loads example CSV (embedded)
 * - Splits into train/test
 * - Runs three models and prints forecasts + MAPE
 */
public class DemandForecastingApp {
    private static final String SAMPLE_CSV =
            "date,sales\n" +
            "2024-01-01,120\n" +
            "2024-02-01,130\n" +
            "2024-03-01,125\n" +
            "2024-04-01,140\n" +
            "2024-05-01,150\n" +
            "2024-06-01,160\n" +
            "2024-07-01,155\n" +
            "2024-08-01,165\n" +
            "2024-09-01,170\n" +
            "2024-10-01,180\n" +
            "2024-11-01,175\n" +
            "2024-12-01,190\n";

    public static void main(String[] args) throws Exception {
        // load sample
        List<CSVLoader.SeriesPoint> pts = CSVLoader.parse(new StringReader(SAMPLE_CSV));
        List<Double> values = CSVLoader.asValues(pts);

        // train/test split: last 3 months as test
        int testSize = 3;
        int n = values.size();
        List<Double> train = new ArrayList<>(values.subList(0, n - testSize));
        List<Double> test = new ArrayList<>(values.subList(n - testSize, n));

        int horizon = testSize;

        List<ForecastModel> models = List.of(
                new MovingAverageModel(3),
                new ExponentialSmoothingModel(0.3),
                new LinearRegressionModel()
        );

        for (ForecastModel model : models) {
            List<Double> fc = model.forecast(train, horizon);
            System.out.println("Model: " + model.name());
            System.out.println("Forecasts for next " + horizon + " periods: " + fc);
            double mape = Metrics.mape(test, fc);
            System.out.printf("MAPE on held-out test: %s\n", Double.isNaN(mape) ? "N/A" : String.format("%.2f%%", mape));
            System.out.println("----");
        }

        // Example: produce 6-month forward forecast using full history
        int future = 6;
        System.out.println("=== Final 6-month forward forecast (using full history) ===");
        for (ForecastModel model : models) {
            List<Double> f = model.forecast(values, future);
            System.out.println(model.name() + " -> " + f);
        }
    }
}

