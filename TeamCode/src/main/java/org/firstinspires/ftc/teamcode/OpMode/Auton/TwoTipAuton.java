package org.firstinspires.ftc.teamcode.OpMode.Auton;

import static com.pedropathing.api.Paths.curve;
import static com.pedropathing.api.Paths.line;

import com.acmerobotics.dashboard.config.Config;
import com.pedropathing.api.PoseFactory;
import com.pedropathing.follower.Follower;
import com.pedropathing.math.Pose;
import com.pedropathing.paths.Path;
import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.hardware.DcMotor;
import com.qualcomm.robotcore.hardware.DcMotorSimple;
import com.qualcomm.robotcore.hardware.Servo;
import com.qualcomm.robotcore.util.ElapsedTime;

import org.firstinspires.ftc.teamcode.OpMode.Auton.pedro.Constants;
import org.firstinspires.ftc.teamcode.OpMode.TeleOp.SubSystem.Constant;
import org.firstinspires.ftc.teamcode.OpMode.TeleOp.SubSystem.Field;
import org.firstinspires.ftc.teamcode.OpMode.TeleOp.SubSystem.Shooter;

@Config
public abstract class TwoTipAuton extends OpMode {

    public static double PRELOAD_RPM = 3550;
    public static double SHOT_1_RPM  = 3525;
    public static double SHOT_2_RPM  = 3525;

    public static double DRIVE_SPEED  = 1.0;
    public static double INTAKE_SPEED = 0.6;

    // slower flower approaches (separate per flower so each can be tuned on its own)
    public static double F1_APPROACH_SPEED = 0.5;   // drive from start to flower 1 line-up (was DRIVE_SPEED 1.0)
    public static double F1_INTAKE_SPEED   = 0.3;   // push into flower 1 (was INTAKE_SPEED 0.6)
    public static double F2_APPROACH_SPEED = 0.5;   // drive from shoot spot to flower 2 line-up (was DRIVE_SPEED 1.0)
    public static double F2_INTAKE_SPEED   = 0.3;   // push into flower 2 (was INTAKE_SPEED 0.6)

    // after each flower: back straight out, then sit still, intake on and ramp down the whole time
    public static double BACKUP_IN          = 3.0;   // how far to back away from the flower
    public static double BACKUP_TOL_IN      = 0.5;   // close enough to the backup spot
    public static double BACKUP_TIMEOUT_SEC = 1.0;   // give up on reaching it after this long
    public static double BACKUP_STOP_SEC    = 0.5;   // time stopped (still intaking) before moving on

    public static double F1_PUSH_X = 8;
    public static double F2_PUSH_Y = 130;

    public static double SPINUP_TIMEOUT_SEC = 3.0;
    public static double FEED_TIME_SEC      = 1.5;
    public static double INTAKE_DWELL_SEC   = 0.3;
    public static double SETTLE_SEC         = 0.6;
    public static double PATH_TIMEOUT_SEC   = 5.0;
    public static double INTAKE_TIMEOUT_SEC = 3.0;
    public static double INTAKE_OFF_AT      = 0.3;
    public static double RAMP_DOWN_AT       = 0.1;

    protected abstract boolean isBlue();

    protected abstract String autonName();

    public class Paths {
        public Path ToFlower1;
        public Path IntakeFlower1;
        public Path BackOff1;
        public Path ToShoot1;
        public Path ToFlower2;
        public Path IntakeFlower2;
        public Path ToShoot2;
        public Path Park;

        public Paths() {
            ToFlower1 = curve(
                    pose(59, 5.1276),
                    pose(45.3728, 47.547),
                    pose(22, 47)
            ).linear(deg(90), deg(180));

            IntakeFlower1 = line(
                    pose(22, 47),
                    pose(F1_PUSH_X, 46.61)
            ).tangent();

            BackOff1 = line(
                    pose(F1_PUSH_X, 47),
                    pose(22, 47)
            ).reverseTangent();

            ToShoot1 = curve(
                    pose(22, 47),
                    pose(27.686, 92.0263),
                    pose(55.12, 123.23)
            ).reverseTangent();

            ToFlower2 = line(
                    pose(55.12, 123.23),
                    pose(48.5, 110)
            ).constant(deg(90));

            IntakeFlower2 = line(
                    pose(48.5, 110),
                    pose(48.5, F2_PUSH_Y)
            ).constant(deg(90));

            ToShoot2 = curve(
                    pose(48.5, F2_PUSH_Y),
                    pose(52.596, 122.6671),
                    pose(55.12, 123.23)
            ).linear(deg(90), deg(275));

            Park = line(
                    pose(55.12, 123.23),
                    pose(10.312, 91)
            ).reverseTangent();
        }
    }


    private Follower follower;
    private Paths    paths;
    private final ElapsedTime pathTimer   = new ElapsedTime();
    private final ElapsedTime shotTimer   = new ElapsedTime();
    private final ElapsedTime opmodeTimer = new ElapsedTime();
    private int pathState = 0;
    private int shotStage = -1;

    private Shooter shooter;
    private DcMotor intake, transfer;
    private Servo   limiter, hood, ramp;

    private double  targetRpm   = 0;
    private boolean intakeOn    = false;
    private boolean rampDown    = false;
    private boolean feeding     = false;
    private boolean limiterOpen = false;
    private boolean hoodUp      = false;

    private final PoseFactory pf = PoseFactory.degrees();

    private Pose START_POS;
    private Pose SHOOT_POS;
    private Pose backupPose;

    public void autonomousPathUpdate() {
        switch (pathState) {

            case 0:
                if (shotDone()) {
                    follow(paths.ToFlower1, F1_APPROACH_SPEED);
                    setPathState(10);
                }
                break;

            case 10:
                if (follower.parametricCompletion() >= RAMP_DOWN_AT) rampDown = true;
                if (pathDone(PATH_TIMEOUT_SEC)) {
                    setIntake(true);
                    follow(paths.IntakeFlower1, F1_INTAKE_SPEED);
                    setPathState(11);
                }
                break;

            case 11:
                if (pathDone(INTAKE_TIMEOUT_SEC)) {
                    follower.hold(follower.pose());
                    setPathState(12);
                }
                break;

            case 12:
                if (pathTimer.seconds() > INTAKE_DWELL_SEC) {
                    startBackup(paths.IntakeFlower1);
                    setPathState(13);
                }
                break;

            case 13: // backing out of flower 1, still intaking
                if (backupDone()) {
                    follower.hold(follower.pose());
                    setPathState(14);
                }
                break;

            case 14: // stopped, still intaking
                if (pathTimer.seconds() > BACKUP_STOP_SEC) {
                    follow(paths.BackOff1, DRIVE_SPEED);
                    setPathState(15);
                }
                break;

            case 15:
                if (pathDone(PATH_TIMEOUT_SEC)) {
                    spinUp(SHOT_1_RPM);
                    follow(paths.ToShoot1, DRIVE_SPEED);
                    setPathState(20);
                }
                break;

            case 20:
                if (intakeOn && follower.parametricCompletion() >= INTAKE_OFF_AT) setIntake(false);
                if (pathDone(PATH_TIMEOUT_SEC)) {
                    setIntake(false);
                    follower.hold(SHOOT_POS);
                    setPathState(21);
                }
                break;

            case 21:
                if (pathTimer.seconds() > SETTLE_SEC) {
                    startShot(SHOT_1_RPM);
                    setPathState(22);
                }
                break;

            case 22:
                if (shotDone()) {
                    spinUp(SHOT_2_RPM);
                    follow(paths.ToFlower2, F2_APPROACH_SPEED);
                    setPathState(30);
                }
                break;

            case 30:
                if (follower.parametricCompletion() >= RAMP_DOWN_AT) rampDown = true;
                if (pathDone(PATH_TIMEOUT_SEC)) {
                    setIntake(true);
                    follow(paths.IntakeFlower2, F2_INTAKE_SPEED);
                    setPathState(31);
                }
                break;

            case 31:
                if (pathDone(INTAKE_TIMEOUT_SEC)) {
                    follower.hold(follower.pose());
                    setPathState(32);
                }
                break;

            case 32:
                if (pathTimer.seconds() > INTAKE_DWELL_SEC) {
                    startBackup(paths.IntakeFlower2);
                    setPathState(33);
                }
                break;

            case 33: // backing out of flower 2, still intaking
                if (backupDone()) {
                    follower.hold(follower.pose());
                    setPathState(34);
                }
                break;

            case 34: // stopped, still intaking
                if (pathTimer.seconds() > BACKUP_STOP_SEC) {
                    spinUp(SHOT_2_RPM);
                    follow(paths.ToShoot2, DRIVE_SPEED);
                    setPathState(40);
                }
                break;

            case 40:
                if (intakeOn && follower.parametricCompletion() >= INTAKE_OFF_AT) setIntake(false);
                if (pathDone(PATH_TIMEOUT_SEC)) {
                    setIntake(false);
                    follower.hold(SHOOT_POS);
                    setPathState(41);
                }
                break;

            case 41:
                if (pathTimer.seconds() > SETTLE_SEC) {
                    startShot(SHOT_2_RPM);
                    setPathState(42);
                }
                break;

            case 42:
                if (shotDone()) {
                    follow(paths.Park, DRIVE_SPEED);
                    setPathState(50);
                }
                break;

            case 50:
                if (pathDone(PATH_TIMEOUT_SEC)) {
                    follower.hold(follower.pose());
                    setPathState(99);
                }
                break;

            case 99:
                break;
        }
    }

    public void shotUpdate() {
        switch (shotStage) {

            case 0:
                if (shooter.atSpeed() || shotTimer.seconds() > SPINUP_TIMEOUT_SEC) {
                    limiterOpen = true;
                    setShotStage(1);
                }
                break;

            case 1:
                if (shotTimer.seconds() > Constant.AUTON_LIMITER_DELAY_SEC) {
                    feeding = true;
                    setShotStage(2);
                }
                break;

            case 2:
                if (shotTimer.seconds() > FEED_TIME_SEC) {
                    feeding     = false;
                    limiterOpen = false;
                    hoodUp      = false;
                    targetRpm   = 0;
                    setShotStage(-1);
                }
                break;
        }
    }

    @Override
    public void init() {
        Constant.ALLIANCE_BLUE = isBlue();

        shooter = new Shooter(hardwareMap);

        intake   = hardwareMap.get(DcMotor.class, Constant.INTAKE);
        transfer = hardwareMap.get(DcMotor.class, Constant.TRANSFER);
        intake.setDirection(DcMotorSimple.Direction.REVERSE);
        transfer.setDirection(DcMotorSimple.Direction.REVERSE);
        intake.setMode(DcMotor.RunMode.RUN_WITHOUT_ENCODER);
        transfer.setMode(DcMotor.RunMode.RUN_WITHOUT_ENCODER);
        intake.setZeroPowerBehavior(DcMotor.ZeroPowerBehavior.FLOAT);
        transfer.setZeroPowerBehavior(DcMotor.ZeroPowerBehavior.FLOAT);

        limiter = hardwareMap.get(Servo.class, Constant.LIMITER);
        hood    = hardwareMap.get(Servo.class, Constant.ADJUSTABLE);
        ramp    = hardwareMap.get(Servo.class, Constant.RAMP);
        limiter.setPosition(Constant.LIMITER_CLOSED);
        hood.setPosition(Constant.HOOD_MIN_POS);
        ramp.setPosition(Constant.RAMP_UP_POS);

        START_POS = pose(59, 5.1276, 90);
        SHOOT_POS = pose(55.12, 123.23, 275);

        follower = Constants.create(hardwareMap);
        paths    = new Paths();
        if (follower != null) {
            follower.setPose(START_POS);
            follower.update();
        }
    }

    @Override
    public void init_loop() {
        telemetry.addData("Auton", autonName());
        telemetry.addData("Follower", follower == null ? "NOT SET UP (Constants.create returned null)" : "ready");
        telemetry.addData("Start", "X=%.1f  Y=%.1f  H=%.0f",
                START_POS.x(), START_POS.y(), Math.toDegrees(START_POS.heading()));
        telemetry.addData("RPM", "preload %.0f / shot1 %.0f / shot2 %.0f", PRELOAD_RPM, SHOT_1_RPM, SHOT_2_RPM);
        telemetry.update();
    }

    @Override
    public void start() {
        opmodeTimer.reset();
        if (follower == null) return;
        follower.setPose(START_POS);
        follower.hold(START_POS);
        startShot(PRELOAD_RPM);
        setPathState(0);
    }

    @Override
    public void loop() {
        if (follower == null) {
            telemetry.addLine("Follower is null. Constants.create() is not finished.");
            telemetry.update();
            return;
        }

        follower.update();
        autonomousPathUpdate();
        shotUpdate();

        shooter.setTargetRpm(targetRpm);
        shooter.update();
        hood.setPosition(hoodUp ? Constant.HOOD_MAX_POS : Constant.HOOD_MIN_POS);
        ramp.setPosition(rampDown ? Constant.RAMP_DOWN_POS : Constant.RAMP_UP_POS);
        limiter.setPosition(limiterOpen ? Constant.LIMITER_OPEN : Constant.LIMITER_CLOSED);
        intake.setPower(intakeOn || feeding ? 1.0 : 0.0);
        transfer.setPower(feeding ? 1.0 : 0.0);

        Pose p = follower.pose();
        Field.saveAutonPose(false, p.x(), p.y(), Math.toDegrees(p.heading()));

        telemetry.addData("Path State",  pathState);
        telemetry.addData("Shot Stage",  shotStage);
        telemetry.addData("Path Busy",   follower.isBusy());
        telemetry.addData("Path Done",   "%.2f", follower.parametricCompletion());
        telemetry.addData("Shooter RPM", "%.0f / %.0f", shooter.velocityRpm, shooter.targetRpm);
        telemetry.addData("Intake",      intakeOn || feeding);
        telemetry.addData("Ramp",        rampDown ? "DOWN" : "UP");
        telemetry.addData("Drive Pos",   "X=%.1f  Y=%.1f", p.x(), p.y());
        telemetry.addData("Heading",     "%.1f", Math.toDegrees(p.heading()));
        telemetry.addData("Time",        "%.1f", opmodeTimer.seconds());
        telemetry.update();
    }

    @Override
    public void stop() {
        shooter.stop();
        intake.setPower(0);
        transfer.setPower(0);
        limiter.setPosition(Constant.LIMITER_CLOSED);
    }

    public void setPathState(int pState) {
        pathState = pState;
        pathTimer.reset();
    }

    public void setShotStage(int sStage) {
        shotStage = sStage;
        shotTimer.reset();
    }

    private void follow(Path path, double speed) {
        follower.follow(path.with(Constants.foresightConfig.maxPathSpeed.at(speed)));
    }

    private boolean pathDone(double timeoutSec) {
        return pathTimer.seconds() > 0.1 && (!follower.isBusy() || pathTimer.seconds() > timeoutSec);
    }

    // Back straight away from the flower by BACKUP_IN, keeping the push heading.
    // Intake and ramp are left as they are (on / down from the push).
    private void startBackup(Path push) {
        Pose p = follower.pose();
        double h = push.endPose().heading();
        backupPose = new Pose(
                p.x() - Math.cos(h) * BACKUP_IN,
                p.y() - Math.sin(h) * BACKUP_IN,
                h);
        follower.hold(backupPose);
    }

    private boolean backupDone() {
        return follower.pose().distance(backupPose) < BACKUP_TOL_IN
                || pathTimer.seconds() > BACKUP_TIMEOUT_SEC;
    }

    private boolean shotDone() {
        return shotStage == -1;
    }

    private void setIntake(boolean on) {
        intakeOn = on;
        rampDown = on;
    }

    private void spinUp(double rpm) {
        targetRpm = rpm;
        hoodUp    = true;
    }

    private void startShot(double rpm) {
        spinUp(rpm);
        setIntake(false);
        setShotStage(0);
    }

    private Pose pose(double x, double y, double heading) {
        return isBlue() ? pf.of(144 - x, 144 - y, heading + 180) : pf.of(x, y, heading);
    }

    private Pose pose(double x, double y) {
        return pose(x, y, 0);
    }

    private double deg(double heading) {
        return Math.toRadians(isBlue() ? heading + 180 : heading);
    }
}